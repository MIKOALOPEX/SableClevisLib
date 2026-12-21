# SableClevisLib

SableClevisLib is a Java library for connecting moving structures to each other or to the world in Minecraft. Mod developers can combine Sable physics constraints, and builders can use an optional wand to set up hinges, springs, ropes and guided motion.

[Download the main JAR](release/) · [下载成品 JAR](release/)

Place the JAR in your game's `mods` folder or use it as a compile dependency in your mod.

## Dependencies and compatibility

Built for **Minecraft 1.21.1**, **NeoForge 21.1.228+** and **Java 21**. Requires **Sable 2.0.0+** and its dependencies.

| Optional mod | Integration |
| --- | --- |
| LDLib2 2.2.23+ | Configuration wand, commands and visual guides |
| Sable Photomancy 1.0.1+ | Copy connections between moving structures. Synaxis can store its own data in the same blueprint. |
| Create 6.0.10+ | Schematic and Quill, Creative placement and Schematicannon printing |
| Create Aeronautics: Toolgun 0.3.9 or 0.4.0 | Native `.excraft` blueprints, portable printers and vehicle containers at 100% scale |

## License

[MIT](LICENSE) · Copyright (c) 2026 MIKOALOPEX. Keep the copyright and permission notices with copies or substantial portions of the project. This credits the original author, including in paid releases. See [attribution and redistribution](docs/en/ARCHITECTURE.md#attribution-and-redistribution).

## Development

To call the Java API, compile against the main JAR and Sable. Attach the matching `-javadoc.jar` in your IDE. The API works independently of the wand and blueprint integrations.

English · [Player guide](docs/en/PLAYER_GUIDE.md) · [API guide](docs/en/API.md) · [Architecture and build](docs/en/ARCHITECTURE.md) · [Consumer.java](examples/consumer/src/main/java/example/clevis/Consumer.java)

简体中文 · [玩家指南](docs/zh/PLAYER_GUIDE.md) · [API 指南](docs/zh/API.md) · [源码与构建](docs/zh/ARCHITECTURE.md)

## AI Disclosure

AI tools contribute to parts of the development process. But **not entirely AI-developed**; human development, review, and testing remain part of the project.
