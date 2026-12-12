# Voxelient | LibGDX voxel rendering and client library

[![Maven Central](https://img.shields.io/maven-central/v/io.github.archan0621/voxelient)](https://central.sonatype.com/artifact/io.github.archan0621/voxelient/0.1.0)
[![License: Apache-2.0](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](LICENSE)

Voxelient connects a Voxelite world to a LibGDX desktop game. It handles first-person camera and input, section mesh compilation and upload, visible face rendering, render layers and screen-space block selection. Your application supplies an OpenGL backend, block textures and game rules.

## Install from Maven Central

Use Java 17 or later. Add this dependency to your Gradle project.

```kotlin
repositories {
    mavenCentral()
}

dependencies {
    implementation("io.github.archan0621:voxelient:0.1.0")
}
```

This dependency includes Voxelite 0.1.0 transitively.

[Official documentation](https://archan0621.github.io/voxelite/) · [Getting Started, including Gradle Groovy and Maven examples](https://archan0621.github.io/voxelite/getting-started/)

## Build from source

Check out a compatible [Voxelite](https://github.com/archan0621/voxelite) revision in the sibling directory `../voxelite`. Use JDK 21 and Gradle 8.10.

```bash
./gradlew test
```

For a runnable desktop integration, see [OpenCraft](https://github.com/archan0621/Opencraft#run-the-game-or-dedicated-server).

## Integration

- Create `VoxelientEngine` with an existing `VoxeliteEngine` and configure the atlas, texture provider and render layer provider. Initialize it on the LibGDX render thread.
- Call `update(delta)` and `render()` in the frame loop and `resize(width, height)` on resize. Dispose the client before disposing the core world.
- Single-player can use the client’s default core update behavior. Set `updateCoreEngine(false)` when your networking or simulation loop owns those updates.

[Rendering guide](https://github.com/archan0621/voxelite/blob/main/docs/guides/libgdx-voxel-engine.md) · [Reference game screen](https://github.com/archan0621/Opencraft/blob/main/src/main/java/kr/co/opencraft/screen/GameScreen.java)

## License

Voxelient's project-authored source code is licensed under the [Apache License, Version 2.0 (Apache-2.0)](LICENSE).

See [NOTICE](NOTICE) for project attribution and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for third-party terms.
