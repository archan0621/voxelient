package kr.co.voxelient.render;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Mesh;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.DepthTestAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute;
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder;
import com.badlogic.gdx.graphics.g3d.model.MeshPart;
import com.badlogic.gdx.graphics.g3d.utils.MeshBuilder;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.math.collision.BoundingBox;
import kr.co.voxelite.util.PerformanceLogger;
import kr.co.voxelite.world.BlockManager;
import kr.co.voxelite.world.BlockRenderLayer;
import kr.co.voxelite.world.Chunk;
import kr.co.voxelite.world.ChunkManager;
import kr.co.voxelite.world.RenderSectionKey;
import kr.co.voxelite.world.SectionBlockSnapshot;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds render meshes for chunks.
 */
public class BlockMeshBuilder {
    private static final BlockRenderLayer[] RENDER_LAYERS = BlockRenderLayer.values();

    private final TerrainMeshPool terrainBuffers = new TerrainMeshPool();
    private final Map<BlockRenderLayer, Material> terrainMaterials = new EnumMap<>(BlockRenderLayer.class);
    private final MeshPart uploadPart = new MeshPart();
    private final Vector3 uploadNormal = new Vector3();
    private MeshBuilder uploadGeometry = new MeshBuilder();
    private final Texture blockAtlas;
    private final int atlasGridSize = 16;
    private final float tileSize = 1.0f / atlasGridSize;
    private final float blockSize = 0.5f;
    private final BlockManager.IBlockTextureProvider textureProvider;
    private final BlockManager.IBlockRenderLayerProvider renderLayerProvider;

    public BlockMeshBuilder(String atlasPath, BlockManager.IBlockTextureProvider textureProvider) {
        this(atlasPath, textureProvider, null);
    }

    public BlockMeshBuilder(
        String atlasPath,
        BlockManager.IBlockTextureProvider textureProvider,
        BlockManager.IBlockRenderLayerProvider renderLayerProvider
    ) {
        blockAtlas = atlasPath != null ? new Texture(Gdx.files.internal(atlasPath)) : null;
        this.textureProvider = textureProvider;
        this.renderLayerProvider = renderLayerProvider;
    }

    public Map<RenderSectionKey, ChunkMesh> buildChunkMeshes(Chunk chunk, ChunkManager chunkManager) {
        Set<Integer> allSections = new HashSet<>();
        for (int sectionY = 0; sectionY < Chunk.getRenderSectionCount(); sectionY++) {
            allSections.add(sectionY);
        }
        return buildChunkMeshes(chunk, chunkManager, allSections);
    }

    public Map<RenderSectionKey, ChunkMesh> buildChunkMeshes(Chunk chunk, ChunkManager chunkManager, Collection<Integer> targetSections) {
        return buildCompiledChunkMeshes(compileSectionSnapshots(captureSectionSnapshots(chunk, chunkManager, targetSections)));
    }

    Map<RenderSectionKey, SectionBlockSnapshot> captureSectionSnapshots(
        Chunk chunk, ChunkManager chunkManager, Collection<Integer> targetSections
    ) {
        if (targetSections == null || targetSections.isEmpty()) {
            return Map.of();
        }

        long started = PerformanceLogger.now();
        Map<RenderSectionKey, SectionBlockSnapshot> snapshots = new HashMap<>();
        for (Integer sectionY : targetSections) {
            if (sectionY != null && Chunk.isValidRenderSectionIndex(sectionY)) {
                RenderSectionKey key = new RenderSectionKey(chunk.getCoord(), sectionY);
                snapshots.computeIfAbsent(key, ignored -> SectionBlockSnapshot.capture(chunk, chunkManager, sectionY));
            }
        }
        long elapsed = PerformanceLogger.now() - started;
        if (PerformanceLogger.shouldLogSlow(elapsed, PerformanceLogger.SLOW_MESH_PREPARE_MS)) {
            System.out.printf("[PERF][BlockMeshBuilder] captureSectionSnapshots chunk(%d,%d): %d ms, sections=%d%n",
                chunk.getCoord().x, chunk.getCoord().z, elapsed, snapshots.size());
        }
        return Map.copyOf(snapshots);
    }

    public Map<RenderSectionKey, SectionBuildInput> prepareSectionBuildInputs(
        Chunk chunk, ChunkManager chunkManager, Collection<Integer> targetSections
    ) {
        Map<RenderSectionKey, SectionBuildInput> inputs = new HashMap<>();
        for (SectionBlockSnapshot snapshot : captureSectionSnapshots(chunk, chunkManager, targetSections).values()) {
            List<BlockData> blocks = new ArrayList<>();
            SectionVisibility visibility = visitVisibleBlocks(snapshot, (position, type, layer, faceMask) -> {
                boolean[] visibleFaces = new boolean[6];
                for (int face = 0; face < visibleFaces.length; face++) {
                    visibleFaces[face] = (faceMask & (1 << face)) != 0;
                }
                blocks.add(new BlockData(position, type, visibleFaces, layer));
            });
            RenderSectionKey key = snapshot.key();
            inputs.put(key, new SectionBuildInput(key, List.copyOf(blocks), sectionBounds(key), visibility));
        }
        return inputs;
    }

    Map<RenderSectionKey, CompiledSectionMesh> compileSectionSnapshots(
        Map<RenderSectionKey, SectionBlockSnapshot> snapshots
    ) {
        Map<RenderSectionKey, CompiledSectionMesh> compiled = new HashMap<>();
        for (SectionBlockSnapshot snapshot : snapshots.values()) {
            compiled.put(snapshot.key(), compileSectionSnapshot(snapshot));
        }
        return compiled;
    }

    CompiledSectionMesh compileSectionSnapshot(SectionBlockSnapshot snapshot) {
        List<GreedyMeshBuilder.MergedQuad> faces = new ArrayList<>();
        SectionVisibility visibility = visitVisibleBlocks(snapshot, (position, type, layer, faceMask) -> {
            for (int face = 0; face < 6; face++) {
                if ((faceMask & (1 << face)) != 0) {
                    faces.add(new GreedyMeshBuilder.MergedQuad(position, 1, 1, type, face, layer));
                }
            }
        });
        return new CompiledSectionMesh(snapshot.key(), List.copyOf(faces), sectionBounds(snapshot.key()), visibility);
    }

    private SectionVisibility visitVisibleBlocks(SectionBlockSnapshot snapshot, VisibleBlockConsumer consumer) {
        if (snapshot.isEmpty()) {
            return SectionVisibility.allVisible();
        }

        RenderSectionKey key = snapshot.key();
        int originX = key.chunkCoord().x * Chunk.CHUNK_SIZE;
        int originY = key.sectionY() * Chunk.RENDER_SECTION_HEIGHT;
        int originZ = key.chunkCoord().z * Chunk.CHUNK_SIZE;
        SectionVisibilityGraph visibility = new SectionVisibilityGraph();
        for (int y = 0; y < Chunk.RENDER_SECTION_HEIGHT; y++) {
            for (int z = 0; z < Chunk.CHUNK_SIZE; z++) {
                for (int x = 0; x < Chunk.CHUNK_SIZE; x++) {
                    int type = snapshot.blockType(x, y, z);
                    if (type < 0) {
                        continue;
                    }

                    BlockRenderLayer layer = getRenderLayer(type);
                    if (isOpaqueForVisibility(layer)) {
                        visibility.setOpaque(x, y, z);
                    }

                    int faceMask = 0;
                    if (isFaceVisible(type, layer, snapshot.blockType(x, y, z + 1))) faceMask |= 1;
                    if (isFaceVisible(type, layer, snapshot.blockType(x, y, z - 1))) faceMask |= 1 << 1;
                    if (isFaceVisible(type, layer, snapshot.blockType(x - 1, y, z))) faceMask |= 1 << 2;
                    if (isFaceVisible(type, layer, snapshot.blockType(x + 1, y, z))) faceMask |= 1 << 3;
                    if (isFaceVisible(type, layer, snapshot.blockType(x, y + 1, z))) faceMask |= 1 << 4;
                    if (isFaceVisible(type, layer, snapshot.blockType(x, y - 1, z))) faceMask |= 1 << 5;
                    if (faceMask != 0) {
                        consumer.accept(new Vector3(originX + x, originY + y, originZ + z), type, layer, faceMask);
                    }
                }
            }
        }
        return visibility.computeVisibility();
    }

    private static BoundingBox sectionBounds(RenderSectionKey key) {
        return Chunk.getRenderSectionBounds(key.chunkCoord(), key.sectionY());
    }

    public Map<RenderSectionKey, CompiledSectionMesh> compileSectionMeshes(Map<RenderSectionKey, SectionBuildInput> sectionInputs) {
        if (sectionInputs == null || sectionInputs.isEmpty()) {
            return Map.of();
        }

        Map<RenderSectionKey, CompiledSectionMesh> compiledSections = new HashMap<>();
        for (Map.Entry<RenderSectionKey, SectionBuildInput> entry : sectionInputs.entrySet()) {
            SectionBuildInput input = entry.getValue();
            List<GreedyMeshBuilder.MergedQuad> faces = new ArrayList<>();
            for (BlockData block : input.blocks()) {
                for (int direction = 0; direction < 6; direction++) {
                    if (block.visibleFaces[direction]) {
                        faces.add(new GreedyMeshBuilder.MergedQuad(
                            block.position, 1, 1, block.blockType, direction, block.renderLayer
                        ));
                    }
                }
            }
            compiledSections.put(entry.getKey(), new CompiledSectionMesh(
                entry.getKey(),
                List.copyOf(faces),
                new BoundingBox(input.bounds().min.cpy(), input.bounds().max.cpy()),
                input.visibility()
            ));
        }
        return compiledSections;
    }

    public Map<RenderSectionKey, ChunkMesh> buildCompiledChunkMeshes(Map<RenderSectionKey, CompiledSectionMesh> compiledSections) {
        if (compiledSections == null || compiledSections.isEmpty()) {
            return Map.of();
        }

        Map<RenderSectionKey, ChunkMesh> sectionMeshes = new HashMap<>();
        for (Map.Entry<RenderSectionKey, CompiledSectionMesh> entry : compiledSections.entrySet()) {
            ChunkMesh mesh = buildCompiledChunkMesh(entry.getValue());
            if (mesh != null) {
                sectionMeshes.put(entry.getKey(), mesh);
            }
        }
        return sectionMeshes;
    }

    public ChunkMesh buildCompiledChunkMesh(CompiledSectionMesh compiledSection) {
        if (compiledSection == null || compiledSection.mergedQuads().isEmpty()) {
            return null;
        }

        ChunkMesh mesh = newTerrainSlot();
        try {
            updateTerrainSlot(mesh, compiledSection);
            return mesh;
        } catch (RuntimeException failure) {
            mesh.dispose();
            throw failure;
        }
    }

    ChunkMesh newTerrainSlot() {
        return new ChunkMesh(terrainBuffers);
    }

    void updateTerrainSlot(ChunkMesh slot, CompiledSectionMesh compiledSection) {
        long started = PerformanceLogger.now();
        List<GreedyMeshBuilder.MergedQuad> quads = compiledSection.mergedQuads();
        Map<BlockRenderLayer, List<GreedyMeshBuilder.MergedQuad>> byLayer = groupQuadsByLayer(quads);
        for (BlockRenderLayer layer : RENDER_LAYERS) {
            List<GreedyMeshBuilder.MergedQuad> layerQuads = byLayer.get(layer);
            int pages = layerQuads == null ? 0 : uploadLayer(slot, layer, layerQuads);
            slot.trimTerrainLayer(layer, pages);
        }
        slot.setBounds(compiledSection.bounds());
        slot.setVisibility(compiledSection.visibility());

        long elapsed = PerformanceLogger.now() - started;
        if (PerformanceLogger.shouldLogSlow(elapsed, PerformanceLogger.SLOW_MESH_BUILD_MS)) {
            System.out.printf("[PERF][BlockMeshBuilder] updateTerrainSlot: mesh=%dms quads=%d%n",
                elapsed, quads.size());
        }
    }

    private int uploadLayer(ChunkMesh slot, BlockRenderLayer layer, List<GreedyMeshBuilder.MergedQuad> quads) {
        Material material = terrainMaterials.computeIfAbsent(layer, this::createMaterial);
        int page = 0;
        int from = 0;
        while (from < quads.size()) {
            int end = from;
            int quadCount = 0;
            while (end < quads.size()) {
                GreedyMeshBuilder.MergedQuad quad = quads.get(end);
                long expandedCount = (long) quad.width * quad.height;
                if (expandedCount <= 0 || expandedCount > TerrainMeshPool.MAX_PAGE_QUADS) {
                    throw new IllegalArgumentException("Terrain quad is outside the supported mesh page size");
                }
                if (quadCount + expandedCount > TerrainMeshPool.MAX_PAGE_QUADS) {
                    break;
                }
                quadCount += (int) expandedCount;
                end++;
            }

            Mesh previous = slot.terrainBuffer(layer, page);
            boolean reuse = TerrainMeshPool.fits(previous, quadCount);
            Mesh buffer = reuse ? previous : terrainBuffers.obtain(quadCount);
            try {
                uploadGeometry.begin(TerrainMeshPool.ATTRIBUTES, GL20.GL_TRIANGLES);
                uploadGeometry.part("terrain", GL20.GL_TRIANGLES, uploadPart);
                uploadGeometry.ensureRectangles(quadCount);
                for (int index = from; index < end; index++) {
                    emitQuad(quads.get(index));
                }
                uploadGeometry.end(buffer);
                slot.setTerrainPage(layer, page++, uploadPart, material);
            } catch (RuntimeException failure) {
                // Discard unfinished builder state and return any buffer the slot did not take.
                uploadGeometry = new MeshBuilder();
                if (!reuse) {
                    terrainBuffers.release(buffer);
                }
                throw failure;
            }
            from = end;
        }
        return page;
    }

    private void emitQuad(GreedyMeshBuilder.MergedQuad quad) {
        int textureIndex = getTextureForFace(quad.blockType, quad.direction);
        float u = textureIndex % atlasGridSize * tileSize;
        float v = textureIndex / atlasGridSize * tileSize;
        createMergedFaceWithRepeatingUV(uploadGeometry, quad.origin, quad.width, quad.height,
            quad.direction, blockSize, uploadNormal, u, v, tileSize);
    }

    private Map<BlockRenderLayer, List<GreedyMeshBuilder.MergedQuad>> groupQuadsByLayer(List<GreedyMeshBuilder.MergedQuad> quads) {
        Map<BlockRenderLayer, List<GreedyMeshBuilder.MergedQuad>> quadsByLayer = new EnumMap<>(BlockRenderLayer.class);
        for (BlockRenderLayer renderLayer : RENDER_LAYERS) {
            quadsByLayer.put(renderLayer, new ArrayList<>());
        }
        for (GreedyMeshBuilder.MergedQuad quad : quads) {
            quadsByLayer.get(quad.renderLayer).add(quad);
        }
        quadsByLayer.entrySet().removeIf(entry -> entry.getValue().isEmpty());
        return quadsByLayer;
    }

    private Material createMaterial(BlockRenderLayer renderLayer) {
        Material material = blockAtlas != null
            ? new Material(TextureAttribute.createDiffuse(blockAtlas))
            : new Material();
        if (renderLayer == BlockRenderLayer.TRANSLUCENT) {
            material.set(new BlendingAttribute(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA, 0.65f));
            material.set(new DepthTestAttribute(GL20.GL_LEQUAL, false));
        } else {
            material.set(new DepthTestAttribute(GL20.GL_LEQUAL, true));
        }
        return material;
    }

    private int getTextureForFace(int blockType, int faceIndex) {
        if (textureProvider != null) {
            return textureProvider.getTexture(blockType, faceIndex);
        }
        return blockType;
    }

    private BlockRenderLayer getRenderLayer(int blockType) {
        if (renderLayerProvider != null) {
            BlockRenderLayer renderLayer = renderLayerProvider.getRenderLayer(blockType);
            if (renderLayer != null) {
                return renderLayer;
            }
        }
        return BlockRenderLayer.SOLID;
    }

    private boolean isOpaqueForVisibility(BlockRenderLayer renderLayer) {
        return renderLayer == BlockRenderLayer.SOLID;
    }

    private boolean isFaceVisible(int blockType, BlockRenderLayer renderLayer, int neighborBlockType) {
        if (neighborBlockType < 0) {
            return true;
        }

        BlockRenderLayer neighborLayer = getRenderLayer(neighborBlockType);
        if (neighborLayer == BlockRenderLayer.SOLID) {
            return false;
        }

        // Water-like blocks should not draw internal faces against the same transparent volume,
        // but they also must not hide solid terrain faces behind them.
        return renderLayer != BlockRenderLayer.TRANSLUCENT
            || neighborLayer != BlockRenderLayer.TRANSLUCENT
            || neighborBlockType != blockType;
    }

    private void createMergedFaceWithRepeatingUV(
        MeshPartBuilder meshBuilder,
        Vector3 origin,
        int width,
        int height,
        int direction,
        float s,
        Vector3 normal,
        float u,
        float v,
        float tile
    ) {
        float blockWidth = 2 * s;
        for (int i = 0; i < width; i++) {
            for (int j = 0; j < height; j++) {
                float offsetX = 0f;
                float offsetY = 0f;
                float offsetZ = 0f;

                switch (direction) {
                    case 0:
                    case 1:
                        offsetX = i * blockWidth;
                        offsetY = j * blockWidth;
                        break;
                    case 2:
                    case 3:
                        offsetZ = i * blockWidth;
                        offsetY = j * blockWidth;
                        break;
                    case 4:
                    case 5:
                        offsetX = i * blockWidth;
                        offsetZ = j * blockWidth;
                        break;
                    default:
                        break;
                }

                createSingleBlockQuad(meshBuilder, origin, offsetX, offsetY, offsetZ, direction, s, normal, u, v, u + tile, v + tile);
            }
        }
    }

    private void createSingleBlockQuad(
        MeshPartBuilder meshBuilder,
        Vector3 origin,
        float offsetX,
        float offsetY,
        float offsetZ,
        int direction,
        float s,
        Vector3 normal,
        float u,
        float v,
        float u2,
        float v2
    ) {
        float x = origin.x;
        float y = origin.y;
        float z = origin.z;
        meshBuilder.setUVRange(u, v, u2, v2);

        switch (direction) {
            case 0:
                normal.set(0, 0, 1);
                meshBuilder.rect(
                    new Vector3(x - s + offsetX, y - s + offsetY, z + s),
                    new Vector3(x + s + offsetX, y - s + offsetY, z + s),
                    new Vector3(x + s + offsetX, y + s + offsetY, z + s),
                    new Vector3(x - s + offsetX, y + s + offsetY, z + s),
                    normal
                );
                break;
            case 1:
                normal.set(0, 0, -1);
                meshBuilder.rect(
                    new Vector3(x + s + offsetX, y - s + offsetY, z - s),
                    new Vector3(x - s + offsetX, y - s + offsetY, z - s),
                    new Vector3(x - s + offsetX, y + s + offsetY, z - s),
                    new Vector3(x + s + offsetX, y + s + offsetY, z - s),
                    normal
                );
                break;
            case 2:
                normal.set(-1, 0, 0);
                meshBuilder.rect(
                    new Vector3(x - s, y - s + offsetY, z - s + offsetZ),
                    new Vector3(x - s, y - s + offsetY, z + s + offsetZ),
                    new Vector3(x - s, y + s + offsetY, z + s + offsetZ),
                    new Vector3(x - s, y + s + offsetY, z - s + offsetZ),
                    normal
                );
                break;
            case 3:
                normal.set(1, 0, 0);
                meshBuilder.rect(
                    new Vector3(x + s, y - s + offsetY, z + s + offsetZ),
                    new Vector3(x + s, y - s + offsetY, z - s + offsetZ),
                    new Vector3(x + s, y + s + offsetY, z - s + offsetZ),
                    new Vector3(x + s, y + s + offsetY, z + s + offsetZ),
                    normal
                );
                break;
            case 4:
                normal.set(0, 1, 0);
                meshBuilder.rect(
                    new Vector3(x - s + offsetX, y + s, z + s + offsetZ),
                    new Vector3(x + s + offsetX, y + s, z + s + offsetZ),
                    new Vector3(x + s + offsetX, y + s, z - s + offsetZ),
                    new Vector3(x - s + offsetX, y + s, z - s + offsetZ),
                    normal
                );
                break;
            case 5:
                normal.set(0, -1, 0);
                meshBuilder.rect(
                    new Vector3(x - s + offsetX, y - s, z - s + offsetZ),
                    new Vector3(x + s + offsetX, y - s, z - s + offsetZ),
                    new Vector3(x + s + offsetX, y - s, z + s + offsetZ),
                    new Vector3(x - s + offsetX, y - s, z + s + offsetZ),
                    normal
                );
                break;
            default:
                break;
        }
    }

    public void dispose() {
        terrainBuffers.dispose();
        if (blockAtlas != null) {
            blockAtlas.dispose();
        }
    }

    public static class BlockData {
        public final Vector3 position;
        public final int blockType;
        public final boolean[] visibleFaces;
        public final BlockRenderLayer renderLayer;

        public BlockData(Vector3 position, int blockType, boolean[] visibleFaces) {
            this(position, blockType, visibleFaces, BlockRenderLayer.SOLID);
        }

        public BlockData(Vector3 position, int blockType, boolean[] visibleFaces, BlockRenderLayer renderLayer) {
            this.position = position;
            this.blockType = blockType;
            this.visibleFaces = visibleFaces;
            this.renderLayer = renderLayer != null ? renderLayer : BlockRenderLayer.SOLID;
        }
    }

    public record SectionBuildInput(
        RenderSectionKey key,
        List<BlockData> blocks,
        BoundingBox bounds,
        SectionVisibility visibility
    ) {
    }

    public record CompiledSectionMesh(
        RenderSectionKey key,
        List<GreedyMeshBuilder.MergedQuad> mergedQuads,
        BoundingBox bounds,
        SectionVisibility visibility
    ) {
    }

    @FunctionalInterface
    private interface VisibleBlockConsumer {
        void accept(Vector3 position, int type, BlockRenderLayer layer, int faceMask);
    }
}
