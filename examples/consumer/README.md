# Using SableClevisLib in a NeoForge mod

[Consumer.java](src/main/java/example/clevis/Consumer.java) shows how to use the public API from another mod. The example compiles against a packaged SableClevisLib JAR. It does not register a mod or add items to the game.

## Compile the example

1. Install JDK 21. Place the main SableClevisLib JAR at `examples/consumer/libs/sableclevislib.jar`.
2. From the repository root, run `./gradlew -p examples/consumer compileJava` or `.\gradlew.bat -p examples/consumer compileJava` on Windows.

To keep the JAR elsewhere, pass `-PclevisJar=path/to/library.jar`. Relative paths start in `examples/consumer/`.

For a source checkout, run these commands from the repository root with JDK 21. Replace `<version>` with the version you are using, including any suffix. For the current build, use `mod_version` from [gradle.properties](../../gradle.properties). On Windows, use `.\gradlew.bat` in place of `./gradlew`.

```sh
./gradlew :assemble
./gradlew -p examples/consumer compileJava "-PclevisJar=../../build/libs/sableclevislib-<version>.jar"
```

Attach the corresponding `-javadoc.jar` in your IDE. Only the main JAR belongs on the compile classpath or in the game.

## Choose an example

| Method | What it does |
| --- | --- |
| `groundHinge` | Selects a loaded body by UUID and pivots it at a world point |
| `openStore`, `watch`, `adjust`, `remove` | Persists the carriage, observes failures, changes travel and removes it |
| `unreadSlots`, `discardConfirmed` | Review unread records for one owner and back them up before clearing a confirmed selection |
| `registerDoors`, `openDoors`, `door`, `removeDoor` | Opts a separate owner into blueprint copying and tracks the original by UUID |
| `registerControlledDoors`, `linkDoor` | Validate each hinge, remap controller links and clear skipped IDs on copies with rollback |
| `piston`, `movePiston` | Declare a slider once and change its motor speed without saving each command |
| `captureLinks`, `restoreLinks` | Save a selection and restore its connections using a blueprint provider's body mapping |
| `spring` | Adds a spring with a specified rest length |
| `attach` | Joins two bodies at a shared pivot and allows rotation and limited travel along X |
| `raw` | Configures a native Sable joint using pre-aligned local frames |
| `limitedWeld` | Aligns the selected faces and drives a rotation inside a limited range |
| `independentFrames` | Slides along world X while turning around the moving structure’s Y axis |
| `layeredRotation`, `rotatingCarriage` | Changes the allowed rotation on one axis as another axis turns |
| `cone` | Combines a shared pivot with a distance limit to bound swing while allowing twist |
| `alignFaces`, `attract` | Pulls two anchors together temporarily |
| `cable`, `slide` | Creates a rope and transfers length between ropes sharing a winch point |

Call `registerDoors` or `registerControlledDoors` during mod setup and `openDoors` in each source and destination level before loading or creating doors. Run level operations on the server thread outside physics callbacks. Choose one implementation for each mechanism and replace the example owner and keys with your own. To persist declarations, call `openStore` once per server level before creating any constraints for that owner.

[API guide](../../docs/en/API.md) · [中文 API 指南](../../docs/zh/API.md) · [Attribution](../../docs/en/ARCHITECTURE.md#attribution-and-redistribution) · [License](../../LICENSE)
