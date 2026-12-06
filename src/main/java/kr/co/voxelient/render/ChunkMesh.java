package kr.co.voxelient.render;

import com.badlogic.gdx.graphics.Mesh;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.Model;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.graphics.g3d.model.MeshPart;
import com.badlogic.gdx.graphics.g3d.model.Node;
import com.badlogic.gdx.graphics.g3d.model.NodePart;
import com.badlogic.gdx.math.collision.BoundingBox;
import kr.co.voxelite.world.BlockRenderLayer;

import java.util.EnumMap;
import java.util.Map;

/**
 * Unified rendering mesh for a chunk.
 */
public class ChunkMesh {
    private static final BlockRenderLayer[] RENDER_LAYERS = BlockRenderLayer.values();

    private final Map<BlockRenderLayer, Model> models = new EnumMap<>(BlockRenderLayer.class);
    private final Map<BlockRenderLayer, ModelInstance> instances = new EnumMap<>(BlockRenderLayer.class);
    private final Map<BlockRenderLayer, TerrainLayer> terrainLayers = new EnumMap<>(BlockRenderLayer.class);
    private final TerrainMeshPool terrainPool;
    private BoundingBox bounds;
    private SectionVisibility visibility = SectionVisibility.allVisible();

    public ChunkMesh() {
        this(null);
    }

    ChunkMesh(TerrainMeshPool terrainPool) {
        this.terrainPool = terrainPool;
    }

    public void setModel(Model model) {
        setModel(BlockRenderLayer.SOLID, model);
    }

    public void setModel(BlockRenderLayer renderLayer, Model model) {
        BlockRenderLayer safeLayer = renderLayer != null ? renderLayer : BlockRenderLayer.SOLID;
        trimTerrainLayer(safeLayer, 0);
        Model previous = models.remove(safeLayer);
        if (previous != null) {
            previous.dispose();
        }

        if (model == null) {
            instances.remove(safeLayer);
            return;
        }

        models.put(safeLayer, model);
        instances.put(safeLayer, new ModelInstance(model));
    }

    public ModelInstance getInstance() {
        return getInstance(BlockRenderLayer.SOLID);
    }

    public ModelInstance getInstance(BlockRenderLayer renderLayer) {
        TerrainLayer layer = terrainLayers.get(renderLayer);
        if (layer != null && layer.root.parts.notEmpty()) {
            return layer.instance;
        }
        return instances.get(renderLayer);
    }

    Mesh terrainBuffer(BlockRenderLayer renderLayer, int pageIndex) {
        TerrainLayer layer = terrainLayers.get(renderLayer);
        return layer != null && pageIndex < layer.root.parts.size
            ? layer.root.parts.get(pageIndex).meshPart.mesh : null;
    }

    void setTerrainPage(BlockRenderLayer renderLayer, int pageIndex, MeshPart part, Material material) {
        TerrainLayer layer = terrainLayers.computeIfAbsent(renderLayer, ignored -> new TerrainLayer(material));
        if (pageIndex == layer.root.parts.size) {
            layer.root.parts.add(new NodePart(new MeshPart(part), layer.material));
            return;
        }
        MeshPart previous = layer.root.parts.get(pageIndex).meshPart;
        if (previous.mesh != part.mesh) {
            terrainPool.release(previous.mesh);
        }
        previous.set(part);
    }

    void trimTerrainLayer(BlockRenderLayer renderLayer, int pageCount) {
        TerrainLayer layer = terrainLayers.get(renderLayer);
        if (layer != null) {
            while (layer.root.parts.size > pageCount) {
                terrainPool.release(layer.root.parts.pop().meshPart.mesh);
            }
        }
    }

    public void setBounds(BoundingBox bounds) {
        if (bounds == null) {
            this.bounds = null;
        } else if (this.bounds == null) {
            this.bounds = new BoundingBox(bounds);
        } else {
            this.bounds.set(bounds);
        }
    }

    public BoundingBox getBounds() {
        return bounds;
    }

    public void setVisibility(SectionVisibility visibility) {
        this.visibility = visibility != null ? visibility : SectionVisibility.allVisible();
    }

    public SectionVisibility getVisibility() {
        return visibility;
    }

    public boolean hasInstance() {
        if (bounds != null) {
            for (BlockRenderLayer layer : RENDER_LAYERS) {
                if (getInstance(layer) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    public boolean hasInstance(BlockRenderLayer renderLayer) {
        return bounds != null && getInstance(renderLayer) != null;
    }

    public void clear() {
        for (Model model : models.values()) {
            model.dispose();
        }
        models.clear();
        instances.clear();
        for (BlockRenderLayer layer : terrainLayers.keySet()) {
            trimTerrainLayer(layer, 0);
            terrainLayers.get(layer).instance.transform.idt();
        }
        bounds = null;
    }

    public void dispose() {
        clear();
        terrainLayers.clear();
    }

    private static final class TerrainLayer {
        private final ModelInstance instance;
        private final Node root;
        private final Material material;

        private TerrainLayer(Material material) {
            Model shell = new Model();
            Node node = new Node();
            node.id = "terrain";
            shell.nodes.add(node);
            instance = new ModelInstance(shell);
            root = instance.nodes.first();
            this.material = material.copy();
            instance.materials.add(this.material);
        }
    }
}
