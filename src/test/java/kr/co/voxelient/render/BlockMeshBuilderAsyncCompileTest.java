package kr.co.voxelient.render;

import kr.co.voxelite.world.BlockRenderLayer;
import kr.co.voxelite.world.Chunk;
import kr.co.voxelite.world.ChunkCoord;
import kr.co.voxelite.world.ChunkManager;
import kr.co.voxelite.world.IChunkGenerator;
import kr.co.voxelite.world.IChunkLoadPolicy;
import kr.co.voxelite.world.RenderSectionKey;
import kr.co.voxelite.world.World;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlockMeshBuilderAsyncCompileTest {

    @TempDir
    Path tempDir;

    @Test
    void snapshotCompilesAllSixBoundariesFromOwnedDataAtNegativeCoordinates() {
        World world = new World(null);
        BlockMeshBuilder builder = new BlockMeshBuilder(null, null,
            type -> type == 6 ? BlockRenderLayer.TRANSLUCENT : BlockRenderLayer.SOLID);
        try {
            ChunkCoord coord = new ChunkCoord(-2, -1);
            Chunk center = new Chunk(coord) {
                @Override public Collection<BlockData> getBlocks() {
                    throw new AssertionError("Snapshot must not enumerate a whole chunk");
                }

                @Override public BlockData getBlock(int x, float y, int z) {
                    throw new AssertionError("Snapshot must not perform point queries");
                }
            };
            center.addBlockLocal(8, 20, 15, 6);
            center.addBlockLocal(9, 21, 0, 1);
            center.addBlockLocal(0, 22, 8, 1);
            center.addBlockLocal(15, 23, 9, 1);
            center.addBlockLocal(7, 31, 7, 1);
            center.addBlockLocal(6, 16, 6, 1);
            center.addBlockLocal(7, 32, 7, 1);
            center.addBlockLocal(6, 15, 6, 1);
            center.markAsGenerated();
            world.applyChunk(center);
            addNeighbor(world, coord.front(), 8, 20, 0, 6);
            addNeighbor(world, coord.back(), 9, 21, 15, 1);
            addNeighbor(world, coord.left(), 15, 22, 8, 1);
            addNeighbor(world, coord.right(), 0, 23, 9, 1);

            RenderSectionKey key = new RenderSectionKey(coord, 1);
            var snapshots = builder.captureSectionSnapshots(center, world.getChunkManager(), Set.of(1));
            while (world.getChunkManager().pollDirtySection() != null) {}
            world.unloadChunk(coord.front());
            assertTrue(world.getChunkManager().isRenderSectionDirty(key));
            center.addBlockLocal(8, 20, 15, 1);
            center.removeBlock(7, 32, 7);
            center.setModified(false);

            var original = builder.compileSectionSnapshots(snapshots).get(key).mergedQuads();
            assertEquals(30, original.size());
            int[] hiddenFaceY = {20, 21, 22, 23, 31, 16};
            for (int direction = 0; direction < hiddenFaceY.length; direction++) {
                int face = direction;
                assertFalse(original.stream().anyMatch(quad -> quad.origin.y == hiddenFaceY[face] && quad.direction == face));
            }
            assertTrue(original.stream().anyMatch(quad -> quad.blockType == 6 && quad.origin.x == -24));

            var updated = builder.compileSectionSnapshots(
                builder.captureSectionSnapshots(center, world.getChunkManager(), Set.of(1))).get(key).mergedQuads();
            assertEquals(32, updated.size());
            assertTrue(updated.stream().anyMatch(quad -> quad.origin.y == 20 && quad.direction == 0));
            assertTrue(updated.stream().anyMatch(quad -> quad.origin.y == 31 && quad.direction == 4));
            assertTrue(updated.stream().noneMatch(quad -> quad.blockType == 6));
        } finally {
            builder.dispose();
            world.dispose();
        }
    }

    private static void addNeighbor(World world, ChunkCoord coord, int x, int y, int z, int type) {
        Chunk neighbor = new Chunk(coord);
        neighbor.addBlockLocal(x, y, z, type);
        neighbor.markAsGenerated();
        world.applyChunk(neighbor);
    }

    @Test
    void prepareAndCompileSectionMeshes_ShouldKeepRequestedSectionsAndGenerateQuads() {
        ChunkManager chunkManager = createChunkManager();
        Chunk chunk = new Chunk(new ChunkCoord(0, 0));
        chunk.addBlockLocal(0, 0f, 0, 1);
        chunk.addBlockLocal(1, 20f, 1, 2);
        chunk.markAsGenerated();
        chunkManager.replaceChunk(chunk);

        BlockMeshBuilder builder = new BlockMeshBuilder(null, null);
        Map<RenderSectionKey, BlockMeshBuilder.SectionBuildInput> inputs =
            builder.prepareSectionBuildInputs(chunk, chunkManager, Set.of(0, 1));

        assertEquals(Set.of(
            new RenderSectionKey(new ChunkCoord(0, 0), 0),
            new RenderSectionKey(new ChunkCoord(0, 0), 1)
        ), inputs.keySet());
        assertEquals(1, inputs.get(new RenderSectionKey(new ChunkCoord(0, 0), 0)).blocks().size());
        assertEquals(1, inputs.get(new RenderSectionKey(new ChunkCoord(0, 0), 1)).blocks().size());

        Map<RenderSectionKey, BlockMeshBuilder.CompiledSectionMesh> compiled =
            builder.compileSectionMeshes(inputs);

        assertFalse(compiled.get(new RenderSectionKey(new ChunkCoord(0, 0), 0)).mergedQuads().isEmpty());
        assertFalse(compiled.get(new RenderSectionKey(new ChunkCoord(0, 0), 1)).mergedQuads().isEmpty());
    }

    @Test
    void prepareSectionBuildInputs_ShouldReturnEmptyInputForNowEmptySection() {
        ChunkManager chunkManager = createChunkManager();
        Chunk chunk = new Chunk(new ChunkCoord(0, 0));
        chunk.addBlockLocal(0, 0f, 0, 1);
        chunk.markAsGenerated();
        chunkManager.replaceChunk(chunk);

        BlockMeshBuilder builder = new BlockMeshBuilder(null, null);
        Map<RenderSectionKey, BlockMeshBuilder.SectionBuildInput> inputs =
            builder.prepareSectionBuildInputs(chunk, chunkManager, Set.of(0, 1));

        assertTrue(inputs.containsKey(new RenderSectionKey(new ChunkCoord(0, 0), 1)));
        assertTrue(inputs.get(new RenderSectionKey(new ChunkCoord(0, 0), 1)).blocks().isEmpty());
    }

    @Test
    void compileSectionMeshes_ShouldCarryRenderLayersIntoMergedQuads() {
        ChunkManager chunkManager = createChunkManager();
        Chunk chunk = new Chunk(new ChunkCoord(0, 0));
        chunk.addBlockLocal(0, 0f, 0, 1);
        chunk.addBlockLocal(2, 0f, 0, 6);
        chunk.markAsGenerated();
        chunkManager.replaceChunk(chunk);

        BlockMeshBuilder builder = new BlockMeshBuilder(
            null,
            null,
            blockType -> blockType == 6 ? BlockRenderLayer.TRANSLUCENT : BlockRenderLayer.SOLID
        );
        Map<RenderSectionKey, BlockMeshBuilder.SectionBuildInput> inputs =
            builder.prepareSectionBuildInputs(chunk, chunkManager, Set.of(0));
        Map<RenderSectionKey, BlockMeshBuilder.CompiledSectionMesh> compiled =
            builder.compileSectionMeshes(inputs);

        BlockMeshBuilder.CompiledSectionMesh section =
            compiled.get(new RenderSectionKey(new ChunkCoord(0, 0), 0));

        assertTrue(section.mergedQuads().stream().anyMatch(quad -> quad.renderLayer == BlockRenderLayer.SOLID));
        assertTrue(section.mergedQuads().stream().anyMatch(quad -> quad.renderLayer == BlockRenderLayer.TRANSLUCENT));
    }

    @Test
    void prepareSectionBuildInputs_ShouldKeepSolidFacesNextToTranslucentBlocks() {
        ChunkManager chunkManager = createChunkManager();
        Chunk chunk = new Chunk(new ChunkCoord(0, 0));
        chunk.addBlockLocal(0, 0f, 0, 1);
        chunk.addBlockLocal(1, 0f, 0, 6);
        chunk.markAsGenerated();
        chunkManager.replaceChunk(chunk);

        BlockMeshBuilder builder = new BlockMeshBuilder(
            null,
            null,
            blockType -> blockType == 6 ? BlockRenderLayer.TRANSLUCENT : BlockRenderLayer.SOLID
        );
        Map<RenderSectionKey, BlockMeshBuilder.SectionBuildInput> inputs =
            builder.prepareSectionBuildInputs(chunk, chunkManager, Set.of(0));
        Map<RenderSectionKey, BlockMeshBuilder.CompiledSectionMesh> compiled =
            builder.compileSectionMeshes(inputs);

        BlockMeshBuilder.CompiledSectionMesh section =
            compiled.get(new RenderSectionKey(new ChunkCoord(0, 0), 0));

        assertTrue(section.mergedQuads().stream().anyMatch(quad ->
            quad.renderLayer == BlockRenderLayer.SOLID
                && quad.blockType == 1
                && quad.direction == 3
        ));
        assertFalse(section.mergedQuads().stream().anyMatch(quad ->
            quad.renderLayer == BlockRenderLayer.TRANSLUCENT
                && quad.blockType == 6
                && quad.direction == 2
        ));
    }

    private ChunkManager createChunkManager() {
        IChunkGenerator generator = (chunk, blockType) -> {
        };
        IChunkLoadPolicy loadPolicy = new IChunkLoadPolicy() {
            @Override
            public boolean shouldLoadToMemory(int chunkX, int chunkZ, int playerChunkX, int playerChunkZ) {
                return false;
            }

            @Override
            public boolean shouldKeepLoaded(int chunkX, int chunkZ, int playerChunkX, int playerChunkZ) {
                return false;
            }

            @Override
            public boolean shouldPregenerate(int chunkX, int chunkZ, int playerChunkX, int playerChunkZ) {
                return false;
            }

            @Override
            public int getMaxLoadedChunks() {
                return 16;
            }
        };
        return new ChunkManager(tempDir.toString(), 0, generator, loadPolicy);
    }
}
