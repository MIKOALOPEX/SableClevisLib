# SableClevisLib

SableClevisLib is a Java library for connecting moving structures to each other or to the world in Minecraft. Mod developers can combine Sable physics constraints, and builders can use an optional wand to set up hinges, springs, ropes and guided motion.

## Dependencies and compatibility

Built for **Minecraft 1.21.1**, **NeoForge 21.1.228+** and **Java 21**. Requires **Sable 2.0.0+** and its dependencies.

| Optional mod | Integration |
| --- | --- |
| LDLib2 2.2.23+ | Configuration wand, commands and visual guides |
| Sable Photomancy 1.0.1+ | Copy connections between moving structures. Synaxis can store its own data in the same blueprint. |
| Create 6.0.10+ | Schematic and Quill, Creative placement and Schematicannon printing |

## License

[MIT](LICENSE) · Copyright (c) 2026 MIKOALOPEX. Retain the copyright and permission notices. Anyone selling a modified copy, including modpack authors, must credit the source or original author. See [attribution](docs/ARCHITECTURE.md#署名与再分发).

## Development

Compile against the main JAR and Sable. If your mod requires this library, declare `sableclevislib` as a required NeoForge dependency. The Java API works independently of the wand and blueprint integrations. The matching `-javadoc.jar` is for your IDE.

[玩家指南](docs/PLAYER_GUIDE.md) · [API 指南](docs/API.md) · [源码与构建](docs/ARCHITECTURE.md) · [Consumer.java](examples/consumer/src/main/java/example/clevis/Consumer.java)
