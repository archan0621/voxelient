package kr.co.voxelient.render;

import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.math.collision.BoundingBox;
import kr.co.voxelite.world.BlockRenderLayer;
import kr.co.voxelite.world.ChunkCoord;
import kr.co.voxelite.world.RenderSectionKey;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class SimpleSectionMeshTest {
    @Test
    void directFacesMatchExpandedGreedyForDenseSparseAndMixedLayerSections() {
        BlockMeshBuilder builder = new BlockMeshBuilder(null, null);
        try {
            for (String pattern : List.of("flat", "solid", "checker", "sparse", "mixed")) {
                List<BlockMeshBuilder.BlockData> blocks = new ArrayList<>();
                Map<Vector3, boolean[]> masks = new HashMap<>();
                for (int x = 0; x < 16; x++) {
                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16; z++) {
                            if (pattern.equals("flat") && y != 0) continue;
                            if (pattern.equals("sparse") && ((x | y | z) & 1) != 0) continue;
                            boolean[] visible = pattern.equals("sparse")
                                ? new boolean[]{true, true, true, true, true, true}
                                : new boolean[]{z == 15, z == 0, x == 0, x == 15,
                                    pattern.equals("flat") || y == 15, y == 0};
                            Vector3 position = new Vector3(x - 16, y + 32, z - 16);
                            int type = pattern.equals("checker") ? 1 + ((x + y + z) & 1) : 1;
                            BlockRenderLayer layer = pattern.equals("mixed")
                                ? BlockRenderLayer.values()[(x + y + z) % 3] : BlockRenderLayer.SOLID;
                            blocks.add(new BlockMeshBuilder.BlockData(position, type, visible, layer));
                            masks.put(position, visible);
                        }
                    }
                }
                var key = new RenderSectionKey(new ChunkCoord(-1, -1), 2);
                var visibility = SectionVisibility.allVisible();
                var input = new BlockMeshBuilder.SectionBuildInput(key, blocks,
                    new BoundingBox(new Vector3(-16, 32, -16), new Vector3(0, 48, 0)), visibility);
                var compiled = builder.compileSectionMeshes(Map.of(key, input)).get(key);
                var legacy = GreedyMeshBuilder.buildGreedyMesh(blocks, masks);

                assertEquals(expand(legacy), expand(compiled.mergedQuads()), pattern);
                assertSame(visibility, compiled.visibility());
                assertTrue(compiled.mergedQuads().stream().allMatch(q -> q.width == 1 && q.height == 1));
                if (pattern.equals("flat")) assertEquals(576, compiled.mergedQuads().size());
                if (pattern.equals("solid")) assertEquals(1536, compiled.mergedQuads().size());
            }
        } finally {
            builder.dispose();
        }
    }

    private record Face(int x, int y, int z, int direction, int type, BlockRenderLayer layer) {}

    private Set<Face> expand(List<GreedyMeshBuilder.MergedQuad> quads) {
        Set<Face> faces = new HashSet<>();
        for (var quad : quads) {
            for (int i = 0; i < quad.width; i++) {
                for (int j = 0; j < quad.height; j++) {
                    int x = (int) quad.origin.x, y = (int) quad.origin.y, z = (int) quad.origin.z;
                    switch (quad.direction) {
                        case 0, 1 -> { x += i; y += j; }
                        case 2, 3 -> { z += i; y += j; }
                        case 4, 5 -> { x += i; z += j; }
                    }
                    assertTrue(faces.add(new Face(x, y, z, quad.direction, quad.blockType, quad.renderLayer)),
                        "Duplicate output face");
                }
            }
        }
        return faces;
    }
}
