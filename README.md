# SableClevisLib

Connect moving structures to each other or to the world in Minecraft. SableClevisLib gives mod developers a Java API for Sable physics constraints and gives builders an optional wand for placing, editing and inspecting them.

[配置棒使用指南](docs/PLAYER_GUIDE.md) · [开发者接入指南](docs/API.md) · [Java examples](examples/consumer/README.md)

## Installation

| Component | Version | Required for |
| --- | --- | --- |
| Minecraft | 1.21.1 | All installations |
| Java | 21 | All installations |
| NeoForge | 21.1.228 or later for Minecraft 1.21.1 | All installations |
| Sable | 2.0.0 or later | Physics |
| LDLib2 | 2.2.23 or later | Configuration wand, commands and visual guides |

Install Sable and its required dependencies, then put one SableClevisLib JAR in the `mods` folder. The tools are included in that JAR. They start automatically when compatible LDLib2 is present. The library works without LDLib2.

Use the same mod version and tool setup on both sides of a multiplayer connection. To turn off the tools, set `enabled = false` in `config/sableclevislib-tools.toml` and restart. With the tools off, constraints saved by the wand stay inactive. Other mods can still use the API.

The wand, command help and player feedback support English and Simplified Chinese. Each player can use their own game language. Other languages fall back to English.

## Your first hinge

1. In Creative mode or with permission level 2, run `/clevis wand`. Hold the wand and press **Tab**.
2. Choose a shared pivot connection. Allow rotation around X and lock the other five axes.
3. Right-click the pivot on the first structure, then right-click the second structure. The first click sets the pivot. The hinge follows the first structure's local X axis, even on a top face. If you pick the world first, it follows the second structure. Choose **Rotation → Frame → Anchor** to turn around the face normal.
4. Run `/clevis status` to inspect the connection or `/clevis id` to copy its UUID.

Wand constraints are shared. Other authorized players can edit them. Bulk changes require permission level 2 and affect only constraints managed by the tools.

## For mod developers

Use the outer JAR as your compile dependency and install it alongside Sable at runtime. The [consumer example](examples/consumer/src/main/java/example/clevis/Consumer.java) demonstrates both entry points.

- [NativeConstraints](src/main/java/com/mikoalopex/sableclevislib/core/NativeConstraints.java) manages native Sable handles and physics callbacks.
- [Clevis](src/main/java/com/mikoalopex/sableclevislib/api/Clevis.java) adds persistent declarations, motion limits, path following, ropes and grouped operations.

Use a distinct owner ID for your mod. Declare and edit constraints on the server thread, outside physics callbacks. Your mod controls access to its own records.

Use `JointRef` for individual constraints and `JointGroup` for grouped creation. Read the current `ConstraintSet.Phase` with `phase()`. A path release removes the constraint without triggering failure retries.

## Build from source

With JDK 21, run `./gradlew build` on Linux or macOS, or `.\gradlew.bat build` on Windows. The distributable JAR is in `build/libs/`. The build uses Sable 2.0.5 and LDLib2 2.2.24. Runtime version ranges describe accepted versions, not a guarantee that every future version has been tested.

### Development runs and formatting

- `./gradlew runClient` launches the client in `run/client`. Use `./gradlew runServer` for a dedicated server in `run/server`. On Windows use `gradlew.bat` for the same tasks.
- Both runs load the library and probe from their source sets with Sable and LDLib2. Keep the packaged library out of the development `mods` directories to avoid duplicate mod IDs. The tool switch works independently in each run directory.
- Run `./gradlew formatJava` to apply the pinned Google Java Format AOSP style. `./gradlew checkJavaFormat` reports differences without editing files. Both tasks cover the library, both sides of the probe and the consumer source. The formatter runs separately from game builds.
- `./gradlew check` also verifies the two language files and diagnostic keys. See the [API guide](docs/API.md) for data format and extension boundaries.

## License and attribution

SableClevisLib by **MIKOALOPEX** is distributed under the [MIT License](LICENSE). Keep the source attribution, copyright notice and permission notice in all copies or substantial portions of the software.

**来源署名须保留。** 复制或分发本项目的全部或实质性部分时，请保留 `Copyright (c) 2026 MIKOALOPEX` 和 MIT 许可声明。

The Gradle Wrapper is distributed under its [Apache 2.0 license](gradle/wrapper/LICENSE).
