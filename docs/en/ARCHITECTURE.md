# SableClevisLib architecture and packaging

English · [简体中文](../zh/ARCHITECTURE.md)

[Source layout](#source-layout) · [Release files](#release-files) · [Integration boundaries](#integration-boundaries) · [Choosing an API](#choosing-an-api) · [Building and running from source](#building-and-running-from-source) · [Attribution and redistribution](#attribution-and-redistribution)

Players and mods that use the API share the same main JAR. See the [README](../../README.md) for installation requirements and the [API guide](API.md) for the programming model.

## Source layout

The tree omits Java package prefixes.

```text
SableClevisLib/
├─ src/main/
│  ├─ java/…/sableclevislib/
│  │  ├─ SableClevisLib.java       Main mod entry point
│  │  ├─ core/                     Native constraints and lifecycle
│  │  ├─ api/                      Composition, queries, assembly and persistence
│  │  │  ├─ geometry/              Curves, path definitions and joins
│  │  │  └─ motion/                Reference frames, motion plans and path tracking
│  │  └─ internal/                 Bindings, drives and motion controllers
│  └─ resources/META-INF/          Main mod metadata
├─ compat/src/main/java/…/compat/
│  ├─ Integrations.java            Optional dependency checks and adapter registration
│  ├─ BlueprintOwners.java         Owners that opt into blueprint copying
│  ├─ common/                      Endpoint filtering, anchor conversion and group restore
│  │  ├─ BlueprintJoints.java     Public capture and placement entry points
│  │  ├─ BlueprintCodec.java      Snapshot encoding, format checks and size limits
│  │  ├─ BlueprintHooks.java      Owner callbacks, block mappings and compensation
│  │  └─ JointPlacement.java      Candidate validation, submission and rollback
│  ├─ photomancy/                  Photomancy save and placement events
│  ├─ create/                      Create schematics and Schematicannon
│  │  ├─ mixin/                    Quill selection, export, read, Creative placement and printing
│  │  ├─ PrinterData.java          Extra data for one placement or cannon initialization
│  │  ├─ QuillNetwork.java         Constraint snapshots for local schematic saves
│  │  ├─ CreateJoints.java         Temporary body IDs within a schematic
│  │  ├─ CannonPlan.java           Material list and print order
│  │  ├─ CannonJob.java            Firing, pausing and resuming a print
│  │  └─ CannonAssembly.java       Body creation and constraint restoration
│  ├─ toolgun/                     Native vehicle archives, selection and container checks
│  └─ AdapterGate.java             Optional mixin version checks
├─ clevisprobe/
│  ├─ src/main/java/               Tool entry point, commands, permissions and server logic
│  ├─ src/main/resources/          Tool metadata and English and Chinese language files
│  ├─ src/client/java/             Interface, picking and world rendering
│  └─ build.gradle                 Tool and client compilation
├─ docs/                           Player and developer guides
│  ├─ zh/                          Simplified Chinese guides
│  └─ en/                          English guides
├─ examples/consumer/              Independently compiled API example
├─ build.gradle                    Library and adapter compilation and JAR packaging
├─ settings.gradle                 Tool subproject registration
└─ gradle.properties               Game, mod and dependency versions
```

### From a request to a physics step

1. The caller gets a `Clevis` or `NativeConstraints` service for a server level and submits a constraint. The wand checks permissions and picked points before submitting through the same public API.
2. `ConstraintSet` indexes the key and both endpoints and coalesces updates to the same entry. `PhysicsWorld` dispatches them at the end of the level tick. For a composite joint, `internal` creates the necessary native constraints. Core manages their handles through `NativePair`.
3. Only entries that need continuous control run on each physics step. A callback can continue, request an update or request release. The set processes changes after the step, then notifies subscribers.
4. Declarations survive temporary body unloads. When the physics scene changes, the service discards references to the old scene. Never call an old handle after that point. Closing the level releases the service. Owners that enabled persistence recover their declarations the next time they open their store.

Core has no dependency on motion composition, the interface or blueprint mods. The wand compiles common and client code separately. Commands, storage and server-side network validation cannot reference the client source set. The compatibility layer compiles after the main library, so the library can run without knowing which blueprint tools are installed.

## Release files

| File | Use |
|---|---|
| `sableclevislib-<version>.jar` | Install in the game's `mods` directory. Use the same file as a compile dependency in other mods. |
| `sableclevislib-<version>-javadoc.jar` | The build generates the developer reference alongside the main JAR. Attach it in your IDE or extract it and open `index.html`. Keep it out of `mods`. |

The main JAR contains three parts.

| Component | Packaging | When it runs |
|---|---|---|
| Library `sableclevislib` | Main JAR | With compatible versions of Minecraft, NeoForge and Sable |
| Blueprint support `compat` | Separate source set with classes packaged directly in the main JAR | Checks Sable Photomancy, Create and Toolgun independently and loads each applicable adapter |
| Configuration wand `sableclevistest` | Tool JAR nested under `META-INF/jarjar/` in the main JAR | With LDLib2 2.2.23 or later and tools enabled, which is the default |

Sable is a required external dependency. Install LDLib2, Create, Toolgun, Sable Photomancy and Synaxis as needed. Synaxis and Clevis can share a Photomancy blueprint. Each mod saves and restores its own records. The Clevis adapters ship with the library.

The game reads the nested tool's metadata at startup. If LDLib2 is missing or too old, or tools are disabled, the tool skips item, command and recurring event registration. Its store stays closed. The blueprint adapters check their own dependencies independently of the wand interface.

## Integration boundaries

**Shared logic.** Mods opt owners into copying through `BlueprintOwners`. The `compat/common` package finds candidate records by endpoint, converts anchors, assigns fresh IDs to copies and restores groups by owner. It copies only active, persistent constraints with both endpoints in the selection. Ground connections, links across the selection boundary and temporary constraints stay in the original scene. Owners with hooks can leave cleanup notices for ground and cross-boundary links. Ordinary copies validate entries individually before group submission. Vehicle containers coordinate all required records in one transaction.

`BlueprintHooks` hands each owner its joint and endpoint mappings. `JointGroup.coordinate` links first activation and compensation without a permanent tick listener. `JointRef.customData` stores detached metadata. Temporary motor commands stay on the live binding and disappear when it is replaced.

Level stores and blueprint compounds track their formats independently of the mod version. Both readers validate markers and accept structurally valid unmarked data. `JointData` protects existing stores from replacement. `JointStorage` handles explicit backups and selected unread records. `BlueprintCodec` validates the format, record count and size before allocating UUIDs. Ordinary copies allow individual rejection. Vehicle containers require a complete submission across owners. These checks run only on load, save, placement or explicit maintenance.

**Sable Photomancy.** The `compat/photomancy` adapter handles save and placement events. Synaxis has its own event handlers. Clevis leaves Synaxis records untouched.

**Create.** The `compat/create` adapter handles the Schematic and Quill, files used by the Schematic Table, Creative placement and Schematicannon printing. At startup, `AdapterGate` decides whether to apply the mixins. `Integrations` uses the same version checks to register snapshot requests.

The [mixin configuration](../../compat/src/main/resources/sableclevislib.create.mixins.json) targets five Create classes. The client requests a server snapshot through the Schematic and Quill. Export writes the constraints in a separate section. Import reuses the file Create already opened. Creative placement and the cannon restore constraints after creating the bodies. Clevis leaves the general printer, Sable and vanilla structure templates unmodified.

**Toolgun.** [Five mixins](../../compat/src/main/resources/sableclevislib.toolgun.mixins.json) apply only to Toolgun 0.3.9 and 0.4.0. Other versions and installations without Toolgun skip this adapter.

| Host class | Integration |
| --- | --- |
| `NativeBlueprintCaptureService` | Scope the traversal and append an optional Clevis section before native compression. |
| `ConnectedSubLevelCollector` | Feed loaded neighbors into the existing queue during capture only. Deletion keeps its original scope. |
| `ContainerCaptureService` | Use the same selection at reservation and at the host's existing rechecks. |
| `PortableStructureContainerItem` | Verify the prepared item before removal and require complete submission during release. |
| `NativeBlueprintPlacementService` | Map saved plots to newly placed bodies while native rollback is still available. The portable printer uses this same path. |

The adapter uses endpoint lookups and adds no background scan, client packets or chunk tickets. Toolgun retains control of block data, inventory, receipts and body rollback. The checks cover submission. They cannot guarantee later physics activation or recovery from a process crash.

Each tool keeps its original structure data. Clevis adds no placeholder blocks or entities to the block list. Reading the structure requires no Clevis Java types. Without the library, the original tool still handles the structure and ignores the extra constraints. Printing physical bodies with the cannon and resuming that part of a print require Clevis.

## Choosing an API

- For **native constraints**, use [NativeConstraints](../../src/main/java/com/mikoalopex/sableclevislib/core/NativeConstraints.java) to submit directly to Sable. Core manages the handles and physics steps independently of the tool and adapters.
- For **composite constraints**, use [Clevis](../../src/main/java/com/mikoalopex/sableclevislib/api/Clevis.java). [JointSnapshot](../../src/main/java/com/mikoalopex/sableclevislib/api/JointSnapshot.java) captures and restores groups, including current rope lengths and independent collision exclusion batches. The library maintains the runtime implementations in `internal`.
- For **blueprint copying**, [compat](../../compat/src/main/java/com/mikoalopex/sableclevislib/compat/) handles save and placement. Create, Toolgun and Photomancy types stay inside their respective adapters. The shared API works independently of all three. The wand participates by default. Other mods can register their persistent constraints with `BlueprintOwners.register(owner)`.
- For **tool permissions**, see [clevisprobe](../../clevisprobe/). Other mods can use the library directly and define their own player permissions.

## Building and running from source

Use JDK 21 and the Gradle Wrapper in the repository. Run the following commands from the repository root. On Windows, replace `./gradlew` with `.\gradlew.bat`.

| Command | Result |
|---|---|
| `./gradlew build` | Compiles the library, adapters and tool, checks language keys, and writes the main and Javadoc JARs to `build/libs/` |
| `./gradlew :javadocJar` | Builds the developer reference separately. Open `build/docs/javadoc/index.html` to browse the HTML. |
| `./gradlew runClient` | Starts a development client in `run/client/` |
| `./gradlew runServer` | Starts a dedicated development server in `run/server/` |
| `./gradlew checkJavaFormat` | Checks Java formatting without changing files |
| `./gradlew formatJava` | Formats sources with the project's Google Java Format AOSP style |

See [gradle.properties](../../gradle.properties), the [root build script](../../build.gradle) and the [tool build script](../../clevisprobe/build.gradle) for versions and repositories. Compile-time Sable and LDLib2 versions can be newer than the minimum runtime versions. The minimum determines eligibility to load. Future releases can still change their APIs.

- **Compile dependencies.** The adapters also compile against Create, Ponder, Photomancy and Toolgun. Gradle resolves dependencies from the declared repositories by default. To supply your own JARs, pass `-PphotomancyJar=<path>` or `-PtoolgunJar=<path>` as needed. These third-party mods remain external to the distribution.
- **Development runs.** Both tasks load the library, adapters and tool from their source sets and include Sable and LDLib2. Avoid installing duplicate copies of the library or tool. To work on a blueprint integration, install that mod and its dependencies in the corresponding run directory's `mods/` folder.
- **Consumer verification.** The [standalone example](../../examples/consumer/README.md) compiles against the packaged JAR and external compile dependencies. It registers no game content and stays out of the main JAR.
- **Documentation.** The Javadoc for the matching release defines public signatures, units, argument constraints and exceptions. The build checks Javadoc structure and references. See the [API guide](API.md) for recipes and the [player guide](PLAYER_GUIDE.md) for in-game steps and troubleshooting.

## Attribution and redistribution

SableClevisLib is available under the [MIT License](../../LICENSE). The original author is **MIKOALOPEX**. Individual users, modpack authors and independent developers may reuse, modify, redistribute or sell the code. **Giving credit does not require listing SableClevisLib as a required mod.** Whether players need a separate installation depends on what your mod calls at runtime.

For free distributions and paid modified releases alike, keep `Copyright (c) 2026 MIKOALOPEX` and the MIT permission notice with copies or substantial portions of the project. These notices satisfy the attribution requirement. The simplest option is to include the original `LICENSE`. You can also include both notices in a bundled third-party notices file. No additional credit is required in the game interface, mod list or release page.

If you want a short credit in your source, title bar, mod description or acknowledgments, you can use the following wording. Keep the notices above with the distribution.

> Based on SableClevisLib by MIKOALOPEX.

The main JAR, embedded tool and Javadoc JAR include the project license at `META-INF/LICENSE`. The Gradle Wrapper has a [separate Apache 2.0 license](../../gradle/wrapper/LICENSE).
