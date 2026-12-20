# Using SableClevisLib in a NeoForge mod

[Consumer.java](src/main/java/example/clevis/Consumer.java) shows how to use the public API from another mod. The example compiles against a packaged SableClevisLib JAR. It does not register a mod or add items to the game.

## Compile the example

1. Install JDK 21. Place the SableClevisLib JAR at `examples/consumer/libs/sableclevislib.jar`.
2. From the repository root, run `./gradlew -p examples/consumer compileJava` or `.\gradlew.bat -p examples/consumer compileJava` on Windows.

To keep the JAR elsewhere, pass `-PclevisJar=path/to/library.jar`. Relative paths start in `examples/consumer/`.

## Choose an example

| Method | What it does |
| --- | --- |
| `attach` | Joins two bodies at a shared pivot and allows rotation and limited travel along X |
| `raw` | Configures a native Sable joint using pre-aligned local frames |
| `limitedWeld` | Aligns the selected faces and drives a rotation inside a limited range |
| `independentFrames` | Slides along world X while turning around the moving structure’s Y axis |
| `layeredRotation`, `rotatingCarriage` | Changes the allowed rotation on one axis as another axis turns |
| `cone` | Combines a shared pivot with a distance limit to bound swing while allowing twist |
| `alignFaces`, `attract` | Pulls two anchors together temporarily |
| `cable`, `slide` | Creates a rope and transfers length between ropes sharing a winch point |

Call these methods on the server thread. Choose one implementation for each mechanism and replace the example owner and keys with your own. To persist declarations, call `openStore` once per server level before creating any constraints for that owner.

[API guide](../../docs/API.md) · [License](../../LICENSE)
