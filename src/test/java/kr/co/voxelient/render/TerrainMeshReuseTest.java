package kr.co.voxelient.render;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Mesh;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.GdxNativesLoader;
import kr.co.voxelite.world.BlockRenderLayer;
import kr.co.voxelite.world.Chunk;
import kr.co.voxelite.world.ChunkCoord;
import kr.co.voxelite.world.RenderSectionKey;
import kr.co.voxelite.world.World;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TerrainMeshReuseTest {
    @Test
    void retainsBuffersOnEditAndReassignsDetachedSlotsAcrossSections() throws Exception {
        GdxNativesLoader.load();
        var previousGl = Gdx.gl;
        var previousGl20 = Gdx.gl20;
        var previousGl30 = Gdx.gl30;
        AtomicInteger generated = new AtomicInteger();
        AtomicInteger deleted = new AtomicInteger();
        GL20 mock = (GL20) Proxy.newProxyInstance(GL20.class.getClassLoader(), new Class<?>[]{GL20.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "glGenBuffer" -> generated.incrementAndGet();
                case "glDeleteBuffer" -> {
                    deleted.incrementAndGet();
                    yield null;
                }
                default -> null;
            });
        Gdx.gl = Gdx.gl20 = mock;
        Gdx.gl30 = null;
        try {
            assertReuse(generated, deleted);
        } finally {
            Gdx.gl = previousGl;
            Gdx.gl20 = previousGl20;
            Gdx.gl30 = previousGl30;
        }
    }

    @SuppressWarnings("unchecked")
    private void assertReuse(AtomicInteger generated, AtomicInteger deleted) throws Exception {
        World world = new World(null);
        ChunkMeshManager manager = new ChunkMeshManager(world, null, null, null);
        try {
            RenderSectionKey first = addSection(world, -1);
            RenderSectionKey next = addSection(world, 3);
            while (world.getChunkManager().pollDirtySection() != null) {}
            var versionsField = ChunkMeshManager.class.getDeclaredField("buildVersions");
            versionsField.setAccessible(true);
            var versions = (Map<RenderSectionKey, Integer>) versionsField.get(manager);
            var meshesField = ChunkMeshManager.class.getDeclaredField("meshes");
            meshesField.setAccessible(true);
            var meshes = (Map<RenderSectionKey, ChunkMesh>) meshesField.get(manager);
            var applicationType = Class.forName(ChunkMeshManager.class.getName() + "$CompiledSectionApplication");
            var application = applicationType.getDeclaredConstructors()[0];
            application.setAccessible(true);
            var apply = ChunkMeshManager.class.getDeclaredMethod("applyCompiledSection",
                world.getChunkManager().getClass(), applicationType);
            apply.setAccessible(true);

            versions.put(first, 1);
            assertEquals(true, apply.invoke(manager, world.getChunkManager(),
                application.newInstance(first, 1, section(first, 24, true))));
            ChunkMesh slot = meshes.get(first);
            var instance = slot.getInstance();
            var part = instance.nodes.first().parts.first().meshPart;
            Mesh oldBuffer = part.mesh;
            assertEquals(4, generated.get());

            assertEquals(true, apply.invoke(manager, world.getChunkManager(),
                application.newInstance(first, 1, section(first, 19, false))));
            assertSame(instance, slot.getInstance());
            assertSame(oldBuffer, part.mesh);
            assertEquals(19 * 6, part.size);
            assertNull(slot.getInstance(BlockRenderLayer.TRANSLUCENT));
            assertEquals(4, generated.get());

            assertEquals(true, apply.invoke(manager, world.getChunkManager(),
                application.newInstance(first, 1, section(first, 40, false))));
            assertSame(instance, slot.getInstance());
            assertNotSame(oldBuffer, part.mesh);
            assertEquals(40 * 6, part.size);
            Mesh grown = part.mesh;
            assertEquals(6, generated.get());

            world.unloadChunk(first.chunkCoord());
            manager.processDirtyChunks(0);
            assertFalse(meshes.containsKey(first));
            assertFalse(slot.hasInstance());

            versions.put(next, 2);
            assertEquals(true, apply.invoke(manager, world.getChunkManager(),
                application.newInstance(next, 2, section(next, 40, false))));
            assertSame(slot, meshes.get(next));
            assertSame(instance, slot.getInstance());
            assertSame(grown, instance.nodes.first().parts.first().meshPart.mesh);
            assertEquals(48f - 0.5f, slot.getBounds().min.x);
            assertEquals(6, generated.get());

            var oversized = section(next, TerrainMeshPool.MAX_PAGE_QUADS + 1, false);
            assertEquals(true, apply.invoke(manager, world.getChunkManager(),
                application.newInstance(next, 2, oversized)));
            assertEquals(2, instance.nodes.first().parts.size);
            assertEquals(TerrainMeshPool.MAX_PAGE_QUADS * 6, instance.nodes.first().parts.first().meshPart.size);
            assertEquals(6, instance.nodes.first().parts.get(1).meshPart.size);
        } finally {
            manager.dispose();
            world.dispose();
        }
        assertEquals(generated.get(), deleted.get());
    }

    private static RenderSectionKey addSection(World world, int chunkX) {
        Chunk chunk = new Chunk(new ChunkCoord(chunkX, 0));
        chunk.markAsGenerated();
        world.applyChunk(chunk);
        return new RenderSectionKey(chunk.getCoord(), 0);
    }

    private static BlockMeshBuilder.CompiledSectionMesh section(RenderSectionKey key, int solid, boolean translucent) {
        Vector3 origin = new Vector3(key.chunkCoord().x * Chunk.CHUNK_SIZE, 0, 0);
        List<GreedyMeshBuilder.MergedQuad> quads = new ArrayList<>();
        for (int i = 0; i < solid; i++) {
            quads.add(new GreedyMeshBuilder.MergedQuad(origin, 1, 1, 0, 4, BlockRenderLayer.SOLID));
        }
        if (translucent) {
            quads.add(new GreedyMeshBuilder.MergedQuad(origin, 1, 1, 6, 4, BlockRenderLayer.TRANSLUCENT));
        }
        return new BlockMeshBuilder.CompiledSectionMesh(key, quads,
            Chunk.getRenderSectionBounds(key.chunkCoord(), key.sectionY()), SectionVisibility.allVisible());
    }
}
