# Voxelient | LibGDX voxel rendering and client library

Voxelient connects a Voxelite world to a LibGDX desktop game. It handles first-person camera and input, section mesh compilation and upload, visible face rendering, render layers and screen-space block selection. Your application supplies an OpenGL backend, block textures and game rules.

## Build from source

Check out a compatible [Voxelite](https://github.com/archan0621/voxelite) revision in the sibling directory `../voxelite`. Use JDK 21 and Gradle 8.10.

```bash
./gradlew test
```

For a runnable desktop integration, see [OpenCraft](https://github.com/archan0621/Opencraft#run-the-game-or-dedicated-server). Voxelient `6079913` was verified with Voxelite `53781fa`.

## Integration

- Create `VoxelientEngine` with an existing `VoxeliteEngine` and configure the atlas, texture provider and render layer provider. Initialize it on the LibGDX render thread.
- Call `update(delta)` and `render()` in the frame loop and `resize(width, height)` on resize. Dispose the client before disposing the core world.
- Single-player can use the client’s default core update behavior. Set `updateCoreEngine(false)` when your networking or simulation loop owns those updates.

[Rendering guide](https://github.com/archan0621/voxelite/blob/main/docs/guides/libgdx-voxel-engine.md) · [Reference game screen](https://github.com/archan0621/Opencraft/blob/main/src/main/java/kr/co/opencraft/screen/GameScreen.java)

## License

This repository does not currently declare a repository-wide license. Contact the maintainers about redistribution.
