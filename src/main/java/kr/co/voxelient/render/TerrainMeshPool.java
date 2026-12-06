package kr.co.voxelient.render;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Mesh;
import com.badlogic.gdx.graphics.VertexAttributes;
import com.badlogic.gdx.graphics.g3d.utils.MeshBuilder;

import java.util.ArrayDeque;
import java.util.Iterator;

/** Render-thread pool of detached vertex/index buffers. Active meshes are owned by their slots. */
final class TerrainMeshPool {
    static final int VERTICES_PER_QUAD = 4;
    static final int INDICES_PER_QUAD = 6;
    static final int MAX_PAGE_QUADS = MeshBuilder.MAX_VERTICES / VERTICES_PER_QUAD;
    static final VertexAttributes ATTRIBUTES = MeshBuilder.createAttributes(
        VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal | VertexAttributes.Usage.TextureCoordinates);

    private static final int MAX_RETAINED_MESHES = 96;
    private static final int MAX_RETAINED_BYTES = 16 * 1024 * 1024;

    private final ArrayDeque<Mesh> idle = new ArrayDeque<>();
    private int retainedBytes;
    private boolean disposed;

    Mesh obtain(int quads) {
        int vertices = quadCapacity(quads) * VERTICES_PER_QUAD;
        for (Iterator<Mesh> iterator = idle.descendingIterator(); iterator.hasNext(); ) {
            Mesh mesh = iterator.next();
            if (mesh.getMaxVertices() == vertices) {
                iterator.remove();
                retainedBytes -= storageBytes(mesh);
                return mesh;
            }
        }

        // GL3 core requires a VAO, which libGDX's SubData implementation does not provide.
        Mesh.VertexDataType bufferType = Gdx.gl30 == null
            ? Mesh.VertexDataType.VertexBufferObjectSubData
            : Mesh.VertexDataType.VertexBufferObjectWithVAO;
        return new Mesh(bufferType, false, vertices,
            vertices / VERTICES_PER_QUAD * INDICES_PER_QUAD, ATTRIBUTES);
    }

    void release(Mesh mesh) {
        if (disposed) {
            mesh.dispose();
            return;
        }
        int bytes = storageBytes(mesh);
        while (idle.size() >= MAX_RETAINED_MESHES || retainedBytes + bytes > MAX_RETAINED_BYTES) {
            Mesh evicted = idle.removeFirst();
            retainedBytes -= storageBytes(evicted);
            evicted.dispose();
        }
        idle.addLast(mesh);
        retainedBytes += bytes;
    }

    void dispose() {
        disposed = true;
        while (!idle.isEmpty()) {
            idle.removeFirst().dispose();
        }
        retainedBytes = 0;
    }

    static boolean fits(Mesh mesh, int quads) {
        int vertices = quads * VERTICES_PER_QUAD;
        return mesh != null && mesh.getMaxVertices() >= vertices
            && mesh.getMaxVertices() <= 4 * quadCapacity(quads) * VERTICES_PER_QUAD;
    }

    private static int quadCapacity(int quads) {
        int lower = Integer.highestOneBit(quads);
        int middle = lower + lower / 2;
        int capacity = quads == lower ? lower : quads <= middle ? middle : lower * 2;
        return Math.max(32, capacity);
    }

    private static int storageBytes(Mesh mesh) {
        return mesh.getMaxVertices() * mesh.getVertexSize() + mesh.getMaxIndices() * Short.BYTES;
    }
}
