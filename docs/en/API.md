# SableClevisLib API guide

English · [简体中文](../zh/API.md)

[Setup](#setup) · [Concepts and units](#concepts-and-units) · [Lifecycle](#lifecycle) · [Recipes](#recipes) · [Combining constraints](#combining-constraints) · [Physics steps and performance](#physics-steps-and-performance) · [Error handling](#error-handling) · [Compatibility](#compatibility)

## Setup

These examples call the SableClevisLib Java API directly. Place the main JAR in your mod project's `libs` directory as `sableclevislib.jar`. Add `compileOnly files('libs/sableclevislib.jar')` to Gradle's `dependencies` block and configure Sable as a compile dependency. See the [example build](../../examples/consumer/build.gradle) for the full setup. Install Sable and SableClevisLib in the game to run these examples.

Choose dependencies based on what your mod needs at runtime. If you reuse source code and your mod runs independently, you can omit `sableclevislib` from your dependencies. For optional features, load the relevant adapter only when the library is present. [Attribution](ARCHITECTURE.md#attribution-and-redistribution) is independent of this choice.

Attach the matching `-javadoc.jar` in your IDE for public signatures, parameter units, preconditions and exceptions. For a complete example, see [Consumer.java](../../examples/consumer/src/main/java/example/clevis/Consumer.java) and the [compilation instructions](../../examples/consumer/README.md). The example registers no mod or items. Each snippet below illustrates a separate task.

## Concepts and units

| Entry point | Use |
|---|---|
| [NativeConstraints](../../src/main/java/com/mikoalopex/sableclevislib/core/NativeConstraints.java) | Submit native Sable configurations and work with the current handle inside a callback. |
| [Clevis](../../src/main/java/com/mikoalopex/sableclevislib/api/Clevis.java) | Combine motions and manage anchors, assembly, paths, ropes, retries and persistence. |

Each service manages its own records per dimension. Query through the same service you used to create the constraint. A borrowed native handle is valid only inside its callback. Create, edit and remove constraints on the server thread outside physics steps. Obtain fresh services and handles after a reload or a change of dimension.

| Concept | Contract |
|---|---|
| Body and ground | A body's ID is its Sable sublevel UUID. Ground is the static world and uses a `null` body UUID. Endpoints must share a dimension and refer to distinct bodies. |
| `Anchor` | A position and a unit quaternion define an anchor. Use `local` for body coordinates, `ground` for world coordinates and `at` for a block position in storage space. `world(level)` returns an empty `Optional` while the body is unloaded. |
| `Mount` and `Joint` | `Mount` records the original picks and mounting method. `Joint.a()` and `Joint.b()` are the anchors used by the solver. For a shared pivot, the second solver anchor comes from transforming the first into the other body's frame. |
| Distance and speed | Use blocks and blocks per second. Angular values default to radians and radians per second. The `degrees` helpers and the game interface use degrees. |
| Time | Wait and retry settings use game ticks, normally 20 per second. A physics callback receives the duration of its step in seconds. A tick can contain multiple steps. |
| Records and handles | One composite constraint has one key and can manage several native handles. Keep the key and retrieve a fresh `JointRef` when you return to the level. |

The library leaves identity and permission checks to the caller. Use your own namespace and check permissions when handling player requests. The `owner` groups records without enforcing access control. Reserve `sableclevistest:bench` for the wand. The API works without LDLib2.

### Declarations and implementations

Use the `Joints` factories to build immutable `Joint` declarations. Each declaration contains a kind, two anchors, `JointMotion` and `JointOptions`. Motion covers locks, limits, drives, guides and angle groups. Options cover collisions, load policy, rope settings and mounting data. Reuse the unchanged part when editing the other. To replace several settings atomically, build a complete declaration and submit it once. The constructor checks that the kind, anchors and both sets of options work together.

Javadoc covers the public types and protected extension methods in `core`, `api`, `api.geometry` and `api.motion`, plus `compat.BlueprintOwners` and the blueprint interfaces in `compat.common`. The library manages solvers, bindings and controllers under `internal`. Commands, networking, permissions and the interface belong to the tool implementation.

## Lifecycle

| Phase | Meaning | What to do |
|---|---|---|
| `QUEUED` | The service accepted a declaration and is waiting for a level flush or weld alignment. | Edits within a tick coalesce. Wait for activation before assuming the joint is in effect. |
| `WAITING` | An endpoint is unavailable or another body in the group is unloaded. | Keep the key and wait for loading. Never substitute ground for a missing body. |
| `ACTIVE` | The binding succeeded. | Read or edit it. Drives, winches and paths can still be moving. |
| `FAILED` | Submission or physics control failed. | Read the diagnostic, fix the cause and retry or remove the record. |
| `REMOVED` | The declaration was unregistered. The old reference is no longer usable. | Close related subscriptions. Obtain a new reference if you recreate it. |

The service can requeue entries when endpoints load or the native scene changes. Permanently deleting a body unregisters its constraints. Closing a level releases the service's runtime resources. Reopen persistent stores when the level returns. Normal release after leaving a path or completing a temporary attraction consumes no failure retries.

## Recipes

| Goal | Starting point | Example methods |
|---|---|---|
| Pivot around Y at a fixed world point | `Anchor.ground` and `Clevis.connect` | `groundHinge` |
| Align faces before applying limits or a drive | [Welds and retries](#welds-and-retries) | `limitedWeld` |
| Use different axes for translation and rotation | [Movement and rotation frames](#movement-and-rotation-frames) | `independentFrames` |
| Vary one axis's limits with another axis | [Rotation angle groups](#rotation-angle-groups) | `layeredRotation`, `nestedRotation` |
| Bound swing while preserving twist | [Conical swing limit](#conical-swing-limit) | `cone` |
| Add a spring, reel a rope or align faces temporarily | [Assembly and flexible constraints](#assembly-and-flexible-constraints) | `spring`, `cable`, `slide`, `alignFaces` |
| Rotate while moving along a track | [Angle groups on paths](#angle-groups-on-paths) | `rotatingCarriage` |
| Find and edit existing constraints | [Creating and tracking](#creating-and-tracking), [Queries and bulk operations](#queries-and-bulk-operations) | `attach`, `watch`, `adjust`, `remove` |
| Copy constraints with a blueprint | [Blueprint integration](#blueprint-integration) | `registerDoors`, `openDoors`, `door`, `removeDoor` |
| Integrate another blueprint provider | [Provider API](#adding-a-blueprint-provider) | `captureLinks`, `restoreLinks` |
| Submit a native constraint to Sable | [Physics steps and performance](#physics-steps-and-performance) | `raw`, `adjustRaw`, `removeRaw` |

## Creating and tracking

Here `level` is the current `ServerLevel` and `joint` is an existing declaration. If you want persistence, open the store before submitting the owner's first record in the level.

```java
// Open persistence before the first declaration for this owner.
var service = Clevis.in(level);
var owner = ResourceLocation.fromNamespaceAndPath("example", "machines");
service.persist(owner, "machines");
var key = Clevis.Key.fresh(owner); // Alternatively, use Clevis.Key.of(owner, uuid).
var ref = service.create(key, joint);
UUID uuid = key.uuid().orElseThrow();
var same = service.find(owner, uuid).orElseThrow();
```

- `create` requires an unoccupied key. `declare` creates or replaces a regular declaration. Use `ref.edit(j -> ...)` to edit an existing record. Temporary attractions, unfinished welds and independent collision exclusions have separate editing restrictions.
- A dimension, `owner` and `slot` identify a record. A custom string slot must contain a non-whitespace character. Look it up with `find(key)`. Use UUID keys for blueprint copying.
- For native constraints, create a key with `NativeConstraints.key(namespace, uuid)` and use `create`, `find` and `Link.remove`. Native declarations last for the current session only.
- `snapshot(predicate)` freezes membership at query time. The entries themselves can still change. `connected(bodyUUID)` finds records with that body at either endpoint. Filter by owner before managing results.
- To capture parameters at a particular instant, call `JointSnapshot.capture(ref)` on the server thread outside a physics step. It includes the current rope length and independent collision exclusion batches. Calling from another thread, using a closed level service or passing a temporary attraction throws `IllegalStateException`.

```java
var subscription = service.listen(change -> {
    // change.key(), first(), second(), previous(), current()
    // The first event has no previous phase. Events arrive after the level flush.
});
// Close the subscription when it is no longer needed.
subscription.close();
```

`Clevis.in(level)` serves the current dimension. Single-record operations return a [JointRef](../../src/main/java/com/mikoalopex/sableclevislib/api/JointRef.java). Read `ConstraintSet.Phase` with `ref.phase()`. Query snapshots and connection graphs also expose `phase()`. `createGroup` returns a [JointGroup](../../src/main/java/com/mikoalopex/sableclevislib/api/JointGroup.java). Initial creation succeeds or rolls back for all members together. Once established, members can be edited and removed independently.

All `ConstraintSet` subclasses support listeners. Notifications follow the batch of updates, so an entry may already have moved on when the callback runs. Closing the level releases its subscriptions. `membershipRevision()` tracks additions and removals. `topologyRevision()` also tracks endpoint changes. Neither detects edits confined to parameters.

## Queries and bulk operations

Here `a` and `b` are body UUIDs and `box` is a world-space `AABB`. Use `service.connected(a)` to inspect one body across owners. Start with `service.select(owner)` to manage only your own records.

```java
// The box uses world coordinates. The two IDs identify bodies.
var ids = JointSelection.bodiesIn(level, box);
var all = service.select(owner);
var inside = all.bodies(ids, JointSelection.Scope.INSIDE);
var pairsOnly = all.bodies(ids, JointSelection.Scope.BOTH);
var anchors = all.anchors(box, JointSelection.Scope.ANY);
var pair = all.where(i -> i.between(a, b));
var ground = all.where(JointSelection.Item::grounded);
var activeRopes = all.where(i -> i.joint().kind() == Joint.Kind.ROPE
                             && i.phase() == ConstraintSet.Phase.ACTIVE);
var loaded = all.where(JointSelection.Item::loaded);
int count = inside.size();
var change = service.collisions(owner).change(inside, CollisionGroups.Source.JOINT, true);
var preview = change.records();
// Review the matched records before applying the change.
var result = change.apply();
// Capture a fresh selection before a second change.
```

The wand defaults to `Scope.INSIDE`. With `bodies`, every non-ground body must be in the set. Ground has no body UUID. With `anchors`, both world positions must lie inside the box, including the ground anchor. `Scope.BOTH` requires two moving bodies and two matches. Use `Scope.GROUND` to match a ground connection when either endpoint is selected.

Bulk operations recheck each record instance, its original request, load and runtime state, and the source of collision exclusions. `applied` counts submissions, `skipped` counts changed entries, and `failures` identifies entries that raised argument or state exceptions. Successful entries can remain applied if others fail. A selection snapshot stays fixed as bodies move and never expands at confirmation.

To clean up loaded constraints in the current dimension, filter for all non-ground bodies being loaded, then call `remove()`. `removeOwned(owner)` includes unloaded declarations. Permanent deletion removes associated records. Temporary unloading puts them into waiting. A missing endpoint alone cannot establish permanent deletion.

## Collision exclusions and restoration

An attached exclusion changes the collision setting on an existing joint. An independent exclusion works even between bodies with no other connection. Contact remains disabled while any source still excludes the pair.

```java
var groups = service.collisions(owner);
var scope = service.select(owner).bodies(ids, JointSelection.Scope.INSIDE);
var requests = groups.requests(scope); // Includes attached and independent exclusions.
var counts = groups.status(ref); // Counts joint requests and independent batches.
groups.setAttached(ref, true); // Disable contact for this joint.
// Capture a new selection after each change.
var preview = groups.change(service.select(owner).bodies(ids, JointSelection.Scope.INSIDE),
                            CollisionGroups.Source.JOINT, false);
var result = preview.apply(); // Restore contacts while keeping the joint.
// Use Source.INDEPENDENT to remove independent exclusions.
// Plan pair exclusions for the selected bodies.
var task = groups.plan(ids, 256);  // The caller sets the pair limit.
var batch = task.batch();
// Advance once per server tick while pairs remain.
int remaining = task.advance(24);
var relations = groups.relations(); // Only independent pairs are included.
// Release the batch with groups.release(batch).
// Clear all batches for one pair with groups.clear(new CollisionGroups.Pair(a, b)).
```

`requests` and `change` operate within one dimension and owner and omit ropes and temporary attractions. Preview and application use the same snapshot checks to skip stale entries. Use `ref.independentCollision()` to identify an independent exclusion. Read batch UUIDs through `CollisionGroups.batches(ref)` or `item.exclusions()` on the snapshot. `status` counts registered requests for the current owner. It cannot tell you whether the bodies are touching.

Each owner reuses one free constraint per pair. With persistence enabled, the declaration retains its sources. Removing one batch leaves other batches intact. Independent exclusions stay out of connection groups. The caller sets the pair count limit and per-step budget. Native creation happens at flush time, so check the phase to confirm activation. If you stop a plan partway through, release its `batch` to undo the portion already submitted. Native callers can build a `FreeConstraintConfiguration` and call `setContactsEnabled(false)` in `configure`.

## Combining constraints

To let the same pair of anchors slide along X and rotate around Y, enable both axes in one `JointActions.of(TX, RY)`. To constrain two different locations separately, create multiple constraints with `createGroup`.

`Joints.combine(left, right)` applies both generic declarations to the same pair of solver anchors. Endpoints and order, movement and rotation frames, collision settings and load policy must match. Neither declaration may have a guide controller. Locks form a union and ranges on the same axis intersect. Combining a declaration that frees only X with one that frees only Y therefore locks both. Conflicting drives on one axis, disjoint limits or different angle groups are rejected.

If only one declaration has a mounting record, the result keeps it. When both have equivalent picks, the left record wins. A shared pivot allows different second picks on the same body. A point weld allows different face orientations at the same point. Conflicting mounting methods or geometry produce `mount_conflict`. Choose one mounting setup before constructing the two declarations.

## Assembly and flexible constraints

Each method in the [Java example](../../examples/consumer/src/main/java/example/clevis/Consumer.java) illustrates a separate operation. Below, `a` and `b` are picked anchors. Use `service` and `owner` from [Creating and tracking](#creating-and-tracking).

```java
// Use two selected anchors on the server thread.
var motion = JointActions.NONE.rotation(Joint.Axis.RY,
    new Joint.Range(0,Math.toRadians(20)),new Joint.Drive(Math.toRadians(10),500,40,1000));
var weld = service.weld(Clevis.Key.fresh(owner), a, b, Weld.DEFAULT, motion);
// Pass the motion to connect to use a shared pivot.
var ball = service.connect(Clevis.Key.fresh(owner), a, b, JointActions.freeRotation());

// Align the faces and twist by a quarter turn.
var options = Attraction.DEFAULT.exact(Math.PI/2);
var pull = service.attract(Clevis.Key.fresh(owner), a, b, options);
// Temporary attraction can be cancelled before expiry.

// Rest length in blocks, stiffness and damping.
var spring = service.create(Clevis.Key.fresh(owner), Joints.spring(a, b, 3, 500, 40));

var spec = new RopeSpec(6, 6, 1, 0.125, RopeSpec.End.B);
var rope = service.create(Clevis.Key.fresh(owner), Joints.rope(a,b,spec));
// Change the winch end while keeping the current rope length.
rope.edit(j -> j.rope(j.rope().winch(RopeSpec.End.A)));
```

**Springs and ropes.** A spring's rest length must be nonnegative. A rope's current and target lengths must both be in the range 1–4096 blocks. Reel speed and radius must be finite and positive. Each rope has one winch end.

**Rotation.** `JointActions.freeRotation()` frees all three rotational axes. `rotation(axis,min,max)` frees and limits one axis. `rotation(axis,range,drive)` can also add a drive. Either `range` or `drive` can be `null`. Chain calls to configure several axes. The API takes radians and the wand takes degrees. The `connect` and `weld` helpers each create one logical record with contact between the two ends disabled by default. For custom contact settings, use `Mount.bind` and `assemble`.

**Weld alignment.** Instant and smooth welds share a confirmation step. On reaching the target, the weld temporarily holds the pose. Starting on the next tick, it checks that the anchors are within 1/32 block and that the full orientation error is at most 0.5°. Only then does it free the requested axes and save the weld. The default wait is unlimited. Set a positive wait limit to enable a timeout.

**Temporary attraction.** The `Attraction` arguments, in order, are approach ticks, maximum anchor distance, hold ticks after arrival, stiffness, damping, force cap, total timeout in ticks, arrival tolerance and whether the ends can collide. An optional final `Attraction.Mode` defaults to `POINT`. Read settings with `ref.attraction()`. Timeout, excess distance, invalid endpoints or removal end the operation. You can inspect and remove a running attraction. To make a persistent joint, create a separate declaration. Filter temporary requests out of bulk edits. Clevis never persists them.

- `POINT` controls the distance between anchors. It damps sideways swinging during approach and pulls on all three axes once the target distance reaches zero.
- `FACE` adds a temporary generic joint to the same position control. It turns the anchors' positive local X axes to point in opposite world directions while leaving twist around the normal free. Alignment follows the shortest rotation over at least 2 ticks to avoid an instant flip. The hold starts when distance is within tolerance and angular error is at most 2°. The force cap applies to each translation axis separately and leaves rotation uncapped.
- `EXACT` uses `Attraction.DEFAULT.exact(twistRadians)`. Supply two face-center anchors with local X pointing outward. Alignment starts from the same pose as a face weld and adds twist around face A's normal. Once the centers are within tolerance and full orientation error is at most 0.5°, a positive hold time switches to a temporary fixed joint. The approach force cap no longer applies. All four edges coincide for equal square faces and a twist that is a multiple of 90°.

All three modes release their temporary joints when they finish. `Attraction.exact(twistRadians)` sets the additional twist. Selecting `Mode.EXACT` again preserves that angle. Switching to point or ordinary face alignment resets it to zero.

**Transferring rope length.** `RopeTransfer.move(from, to, blocks, speed)` takes two active ropes whose winches share a body ID and local position. It shortens the source target and lengthens the receiving target, replacing the previous targets based on actual paid-out lengths. The caller chooses when, how far and in which direction to transfer. The ropes run independently. Coordinate them if one side stops, unloads or receives another command. Transfer does not simulate automatic slipping or hook tension.

`ref.ropePoints(maxPoints)` samples world positions on demand. Points always run from A to B, even with the winch at B.

### Load adaptation

`joint.load(LoadPolicy.of(0.5))` scales stiffness and damping on all driven axes by the square root of the load ratio. To adapt selected axes, use `new LoadPolicy(0.5, 1, 1, Set.of(Joint.Axis.TX, Joint.Axis.RZ))`. The first three arguments are strength, reference mass and reference moment of inertia. Strength ranges from 0 to 1. Use `LoadPolicy.OFF` to disable adaptation. Other axes retain their original gains.

### Movement and rotation frames

Set the two frames independently with `com.mikoalopex.sableclevislib.api.motion.AxisFrame`. This weld slides along world X and lets the moving body rotate ±30° around its own Y axis.

```java
var motion = JointActions.of(Joint.Axis.TX, Joint.Axis.RY)
    .withMovementFrame(AxisFrame.WORLD)
    .withRotationFrame(AxisFrame.BODY_B)
    .rotation(Joint.Axis.RY, -Math.PI / 6, Math.PI / 6);
var ref = service.weld(Clevis.Key.fresh(owner), a, b, Weld.DEFAULT, motion);
```

Pass the same `motion` to `service.connect` or `motion.between(a, b)`. To change only the rotation frame on an existing joint, call `ref.edit(j -> j.withRotationFrame(AxisFrame.AUTO))`. To add or remove axes, start with `JointActions.from(j)` and use `applyTo(j)` to retain applicable limits and drives.

- `ANCHOR` is the default for regular translation. `AUTO` applies only to rotation. It follows body A's sublevel axes, or B's when A is ground. `rotationChoice()` preserves the automatic choice. `rotationFrame()` returns the resolved frame. `Joints.rotary` defaults to the body's RX. Choose `ANCHOR` explicitly to turn around the anchor normal.
- `BODY_A` and `BODY_B` track the respective body's local axes. `WORLD` stays aligned with the world. For a connection, A is the first pick. For a weld, A is the base and B moves. Ground always becomes A in a weld. The anchors and face alignment angle determine the assembled pose, which defines zero for motion, limits and drives.
- `new AxisFrame(AxisFrame.Space.BODY_A, x, y)` takes two `PathDefinition.Point` directions. X keeps the supplied direction, Y determines orientation around X and the right-hand rule gives Z. Zero or collinear vectors are rejected. `Joints.combine` requires matching movement and rotation frames across the two declarations.
- A regular joint needs separate native submissions only when both movement and rotation need oriented axes and their frames differ. They still share one record. Assembly sets static axes once. Following axes are rewritten only when their directions change. Angle groups, paths and locks retain the controllers they need.

### Rotation angle groups

```java
var layers = new RotationLayers(Joint.Axis.RX, Joint.Axis.RZ, java.util.List.of(
    RotationLayers.Band.degrees(-15, 15, 0, 45),
    RotationLayers.Band.degrees(15, -15, 0, 60)
), RotationLayers.Overlap.REJECT);
var motion = JointActions.NONE.layered(layers);
var link = service.connect(Clevis.Key.fresh(owner), a, b, motion);
// Pass the motion to weld to align the selected faces first.
```

- `Consumer.layeredRotation` demonstrates both entry points. The main axis uses the chosen rotation frame. The follower turns with the main axis. Choose any two distinct rotational axes. For a single axis, pass `null` for `child` and each band's `allow`. A group contains 1–16 bands. A band can delegate to another group, with up to three distinct axes in the tree.
- Constructors take radians. `AngleArc.degrees` and `Band.degrees` take degrees. `AngleArc.reverse()` returns the complementary arc. `wraps()` checks whether the arc crosses ±180°. `relation()` distinguishes disjoint, touching, overlapping and identical arcs. Use `contains` for membership and `distance` for the minimum angular distance to the arc. A main band cannot be a single point. Use `AngleArc.FULL` for a full circle.
- The example and wand default to `Overlap.REJECT`. `FIRST` and `LAST` select the follower limit by list order where bands overlap. Touching bands are valid. `at(angle)` returns the matching band or `null` in a gap. `component(angle)` merges touching and overlapping main-axis ranges and chooses the continuous interval containing the angle or the nearest one.
- If the axes of a generic joint already match, call `ref.edit(j -> j.withLayers(layers))` to update it or `withLayers(null)` to remove the group. Choose either ordinary rotational limits or band limits for the same motion. A drive retains its requested target. At runtime the current band bounds the effective target. `RotationLayers.Reader` reads the two actual angles from the relative orientation.
- A logical record has one UUID. A fixed pivot with a full-circle main axis and no main drive can reuse one native joint. When the main and follower axes need separate control, the implementation uses two native generic joints without an intermediate body. A static single axis needs no per-step update. With two axes, the actual pose updates the follower frame. Follower limits are rewritten only when the interval changes.

### Third axis and subgroups

```java
var sub = new RotationLayers(Joint.Axis.RZ, Joint.Axis.RY, java.util.List.of(
    RotationLayers.Band.degrees(0,25,0,10),
    RotationLayers.Band.degrees(25,60,0,40)), RotationLayers.Overlap.REJECT);
var tree = new RotationLayers(Joint.Axis.RX, Joint.Axis.RZ,
    java.util.List.of(RotationLayers.Band.branch(AngleArc.FULL,sub)),
    RotationLayers.Overlap.REJECT);
var motion = JointActions.NONE.layered(tree);
```

The parent's follower must be the subgroup's main axis. Each subgroup band sets its own range for the last axis. A branch with no third-axis setting holds that axis at zero. Initial binding and subgroup changes select the continuous interval containing the current angle or the nearest interval. Each subgroup has its own overlap policy.

The three rotations run in order around local axes. `RotationLayers.ThreeAngles` reads actual angles in that same order. Near ±90° on the middle axis, the first and last angles no longer have a unique decomposition, so the reader favors continuity with its previous result. A third axis adds one native generic joint to the two-axis setup. See `Consumer.nestedRotation()`.

### Welds and retries

```java
// This weld has a finite timeout. The default waits until alignment or removal.
var ref = service.weld(Clevis.Key.fresh(owner), a, b, Weld.DEFAULT.withTimeout(100))
    .retryOnFailure(2, 40);
```

- `withTimeout(100)` allows another 100 loaded game ticks after movement ends. Zero removes the limit. A blocked weld keeps the same temporary positioning joint and target without repeatedly teleporting the body. With persistence enabled, the service saves only after verification and successful creation of the final joint. Unfinished welds do not survive a world restart.
- `QUEUED` includes waiting for alignment. `WAITING` means endpoints are unavailable. Loading them can resume the operation automatically. The service also schedules a rebuild when it detects that an active native joint became invalid. Neither case requires failure retries.
- `FAILED` means creation, an update, a validity check or a physics controller threw an exception. Examples include an explicit weld timeout or a native handle creation failure. Read `ref.diagnostic()` for structured details and `ref.error()` for an English summary. Parameters rejected before submission create no failed record. Initial group failure rolls back the whole group. Inspect `group.failure()`.
- `REMOVED` covers explicit removal, permanent body deletion, attraction expiry and exceeding `joint.releaseDistance(blocks)` on a path. Leaving the path unregisters the key, endpoint indexes and saved declaration without spending a retry. Set the distance to 0 to disable this release.
- `retryOnFailure(2,40)` allows up to two more attempts after the first failure, 40 ticks apart. Successful activation resets the counter. Retries default to off. `retryOnFailure(0,0)` turns them off again. The setting belongs to the live reference. Reapply it after loading if needed. Temporary attractions and members still undergoing initial group creation cannot use this setting.
- On an independent, non-temporary entry in `FAILED` or `WAITING`, call `ref.retry()` to requeue immediately with the same key and a fresh retry count. `ref.remove()` cancels it. The wand cleans up its own records after 200 consecutive failed ticks. Other callers manage their own failed entries.

### Conical swing limit

`Consumer.cone(level, pivot, other, 30)` combines a freely rotating shared pivot and a maximum anchor distance without adding an intermediate body. The initial centerline follows the first pick's X axis. On each body, take a local point 1 block from the pivot along that line. A 30° swing limit gives a maximum distance of `2 × sin(15°) ≈ 0.517638` blocks. For equal arms, use `2 × arm length × sin(maximum swing / 2)`. Measure the swing from the centerline to the cone boundary.

The pivots must coincide. Twist around the arm leaves the distance unchanged, so twist stays free. Separate limits on two axes produce a different boundary. This example covers a circular cone with a fixed shared pivot and free twist. Elliptical cones, independent twist limits and relative pivot translation fall outside its scope. `createGroup` establishes the two records together. They run independently afterward. Use the returned group's `remove()` to remove both.

### Angle groups on paths

```java
var path = RailPath.arc(5, 1.2);
var carriage = Joints.track(host, follower, path).withLayers(layers);
var ref = service.create(Clevis.Key.fresh(owner), carriage);
ref.edit(j -> j.hold(2));
ref.edit(Joint::resume);
```

- Reuse the X → Z `layers` from [Rotation angle groups](#rotation-angle-groups). `Consumer.rotatingCarriage` shows a three-axis example. One logical record stores the path, rotations and drives. TX controls travel. Angle groups measure against the path's independent rotation frame after factoring out the orientation specified by travel. Rotation control and travel use separate native handles.
- On a path, `withLayers` frees the axes in the group and locks those outside it. Clearing the group locks all three rotational axes. Call `release(axis)` before removing a driven axis. Choose one of tangent rotation (`twist`), enabled independent rotation or an angle group. Lateral movement and travel-based actions work with any of them. The path editor submits bands and frames with the path draft. The server checks the current revision.
- XY, XZ, YX, YZ, ZX and ZY each mean the first axis carries the second. All branches share the axis order. You can subdivide ranges on the third axis too. An absent child holds the lower axis at zero for that band. The editor preserves empty branches when reopened. For a single band on one axis that does not cross the ±180° seam, the tool uses native limits without a band controller.
- `Joints.asTrack` can convert a finite straight slider, its angle group and its drives to a path while retaining anchor order. The movement direction must be fixed relative to the path host. If B is ground, conversion must swap the ends. With an existing angle group this would change the meaning of rotation order, so automatic conversion is unavailable in that case.

### Movement and rotation on paths

```java
// Freedoms and MotionPlan are in com.mikoalopex.sableclevislib.api.motion.
var lower = Freedoms.Item.free(Joint.Axis.RY)
    .limits(new Joint.Range(0, Math.toRadians(20)));
var upper = Freedoms.Item.free(Joint.Axis.RY)
    .limits(new Joint.Range(Math.toRadians(35), Math.toRadians(40)));
var axes = Freedoms.NONE.withMovementFrame(AxisFrame.TANGENT)
    .withRotationFrame(AxisFrame.BODY_B)
    .add(lower).add(upper);
var updated = plan.withFreedoms(axes);
```

Paths store both frames in `Freedoms`. You can also call `Joint.withMovementFrame` and `Joint.withRotationFrame` directly. TX represents travel. Lateral movement defaults to `TANGENT`. Other frames project the chosen Y axis onto the plane perpendicular to the track. When only TZ is enabled, Z takes priority. If the reference axis is parallel to the tangent, another axis determines orientation.

Independent rotation defaults to `AUTO`. Choose `TANGENT` to follow the path tangent or `LINKED` to follow the pose after travel-based motion. `twist` specifically rotates around the tangent. Disable it before changing the rotation frame. Each independent rotational axis submits one effective channel.

Travel actions in `MotionPlan.Layer` compile ahead of time. `layer.inFrame(MotionPlan.Frame.BODY_B, a, b, worldA, worldB)` captures B's orientation at selection time. The `worldA` and `worldB` quaternions are the world orientations of the anchors. Get them by calling `frame()` on each pose returned by `Anchor.world(level)`. `BODY_A` and `WORLD` also sample once. Compiled geometry stays fixed. Use independent motion for continuous tracking. To use the previous layer, anchor or tangent, pass `PARENT`, `HOST` or `TANGENT` to `layer.inFrame(frame)`.

By default, adding an item compares every parameter except its ID. An exact match retains the existing record and UUID. Developers can call `axes.mergeIdentical(false)` before adding items to keep identical records. The solver still shares their channel. The wand uses the default.

Different ranges remain separate records. Overlapping ranges with the same drive merge during solving. Overlaps with different drives and multiple same-axis entries with missing limits are rejected. For disjoint ranges, binding or rebuilding chooses the interval containing the current angle or the nearest interval. The gap remains forbidden. The controller never jumps across it. Angles use radians.

## Physics steps and performance

For the native entry point, the factory passed to `create` supplies a fresh Sable configuration on each build or rebuild. `configure` replaces the configuration callback. It applies to the current handle and runs again after a rebuild. Native properties the callback leaves untouched can keep their old values. `onStep` holds one callback. Use `onStep(null)` to stop it. Never cache or remove a borrowed handle or pass it to an asynchronous task.

### Runtime motor control

Declare a drive on each required axis once. Wait for `ACTIVE` and send commands on the server thread outside physics callbacks. The example uses the `piston` factory in [Consumer.java](../../examples/consumer/src/main/java/example/clevis/Consumer.java). Choose one command for the current control mode.

```java
piston.runtimeMotor(TX, new Joint.Drive(3.0, 1200, 80, 5000));
piston.runtimeSpeed(TX, -0.5, 1200, 80, 5000);
piston.clearRuntimeMotor(TX);
```

The first command targets 3 blocks. The second retracts at a requested 0.5 blocks per second. The last restores the declared settings on TX only. Both commands accept stiffness, damping and a force or torque cap in that order. A zero cap means unlimited. Use radians and radians per second for rotations. A speed of zero holds the current reference. Positive stiffness is required for speed control. Sable receives position targets at each physics step with bounded lead, so a blocked actuator can move more slowly.

Overrides affect only existing `Joint.drives()` motors. They preserve the UUID, declaration and native handles. They never mark the store dirty or enter snapshots and blueprints. Identical commands are ignored. Changing the declaration, losing the binding or reloading clears the overrides. A runtime TX command suppresses guide auto-lock. Entry, held travel and temporary attraction reject commands. Springs accept non-negative length targets only. Path freedom channels, winches and drives managed directly through native handles have their own controllers.

### Advanced extension points

For direct control over native handles and submission timing, extend `ConstraintSet<K, E>` and `ConstraintSet.Entry<K>`. Obtain the per-level instance through the set's `service`. The set owns its entries. Call `submit` to register a key and endpoints, using `null` for ground. Reuse the entry for subsequent changes to that key. Call `schedule` to queue another update.

- Create or update handles in `apply`. The owning set calls `activate` to mark the entry active, `waitForBodies` for unavailable endpoints and `schedule` for another submission.
- Only `activate(entry, true)` enables `step` on every physics step. Pass `false` for static constraints. Use `valid` to check existing handles.
- `detach` releases handles that can still be called and must be safe to repeat. After scene destruction, `discard` only clears references. `retire(entry, null)` removes an entry normally. Use `onRemoved` to unregister associated resources.

A custom entry's `step` returns a `ConstraintSet.StepResult`. `CONTINUE` keeps running. `APPLY` requests an update at the level flush. `RELEASE` requests normal removal at that flush. Both requests suspend further physics steps for the entry. Editing the set directly from a physics callback throws an exception.

### Capacity and runtime costs

| Component | Limits and behavior |
|---|---|
| Angle groups | 1–16 bands per group. Each distinct axis can appear only once in the rotation order. |
| Paths | A compiled table has 2–4097 samples. Paths compile on demand. Multiple mechanisms can reuse one immutable path. |
| Travel and independent actions | `MotionPlan` accepts up to 64 layers and requires exactly one enabled path layer. `Freedoms` accepts up to 64 items. A follower can use travel TX or another enabled axis as input. Cycles are invalid. |
| Independent collision exclusions | Selecting N bodies can produce `N × (N − 1) / 2` pairs. Bound the total with `plan` and spread submissions across ticks with `advance`. |

Dynamic constraints update on physics steps. Every 10 game ticks the service also polls up to 32 declarations to check handles and endpoints waiting to load. With a stable total, a sweep of N records takes at most `10 × ceil(N / 32)` ticks. Endpoint load events can trigger earlier updates. Graph and region queries and rope sampling run on demand.

The wand manages its records separately. While a player subscribes, the server checks panel data every 3 ticks. Unchanged content skips regular snapshot serialization and transmission. Snapshots are limited to 512 KiB. With rope guides visible, the selected rope uses up to 64 samples per tick. Other visible ropes synchronize at the panel refresh rate. Unchanged samples stay off the network.

## Error handling

| Where the problem appears | How to handle it |
|---|---|
| Construction or synchronous submission | Catch `IllegalArgumentException` or `IllegalStateException` and classify it with `Diagnostic.from(ex)`. Correct the input or timing of the call first. |
| Submitted record | Listen for `FAILED` and look up the reference again, or read `ref.phase()` and `ref.diagnostic()`. See [Welds and retries](#welds-and-retries) for retry counts and intervals. |
| Initial group creation | Synchronous validation may throw directly. After receiving a group, check `group.failure()` and each member's phase. Initial binding failure rolls back the whole group. |
| Bulk edit | Inspect `applied()`, `skipped()` and `failures()` separately. Query changed entries again to avoid repeating successful operations. |

### Error codes and translation

After catching an argument or state exception, call `Diagnostic.from(exception)` for the error code `code()`, read-only parameter list `arguments()` and English description `message()`. For example, `band_overlap` supplies the two conflicting band numbers in order. `occupied_slot` supplies the occupied slot name. Unclassified external exceptions use `unclassified`. Branch on the code because the English wording can change.

`ref.diagnostic()` and `group.failure()` return `null` when there is no failure. Resubmission clears the previous failure on an entry. In a bulk result, `failures()` maps each failed `Clevis.Key` to its diagnostic. The tool looks up `sableclevistest.error.api.<code>` and substitutes arguments in order. External errors with no matching translation get a generic message.

Library exceptions and logs use English. The tool's [language resources](../../clevisprobe/src/main/resources/assets/sableclevistest/lang/) include `zh_cn.json` and `en_us.json`. The client reads interface text through the game's language system. The server formats command, selection and action feedback in each recipient's language. Other languages fall back to English. Preserve commands, arguments and format placeholders when translating.

## Compatibility

### Persistence

To restore constraints after restart, call `persist(owner, name)` before declaring any records for the owner in each server level. Choose a stable owner and storage name specific to your mod. Names must be nonempty and contain only lowercase English letters, digits and underscores. Different owners in a namespace need distinct storage names. Reopening with the same arguments is safe.

If a record fails to parse, its key stays reserved to prevent accidental replacement. An owner or structure mismatch for the whole store prevents opening it. Preserve the original data and check diagnostics before attempting recovery. Persistence stores declarations, rope lengths and exclusion batches. Native handles are recreated. Avoid relying on the internal serialization layout or assuming automatic migration between releases. Back up worlds before upgrading and use matching versions on both sides of a multiplayer connection.

Valid unmarked stores open directly and receive a marker on the next normal save. An unknown or malformed marker, damaged file or owner mismatch prevents the store from opening. Catch `IllegalStateException` from `persist` and suspend writes for that owner in this level. Other owners can continue. Preserve the file. When downgrading, restore a pre-upgrade world backup because older readers may ignore new fields.

Use `JointStorage` on the server thread outside physics callbacks. Each operation targets one open owner store in the current level. The caller controls access.

- `unread(service, owner)` returns the original slot names that could not be parsed. Waiting and failed live declarations are excluded.
- `backup(service, owner)` writes a snapshot under the dimension's `data/clevis-backups/` directory and returns its file name. It includes stored declarations, collision batches, custom NBT and unread records.
- `discardUnread(service, owner, selected)` takes a confirmed, nonempty set of slot names and returns the backup file name. If any selected key is no longer unread or backup fails, all records remain intact. See `Consumer.unreadSlots` and `Consumer.discardConfirmed`.

### Runtime environment

See the [README](../../README.md) for minimum dependencies and optional integrations. Compile and run against the same main JAR version and attach its matching Javadoc. Isolate references to optional mods in dedicated adapters when loading conditionally.

### Blueprint integration

The [compatibility layer](../../compat/src/main/java/com/mikoalopex/sableclevislib/compat/) compiles separately. Each adapter loads independently. They share anchor conversion, selection filtering and group restoration.

- Sable Photomancy 1.0.1 and later expose blueprint events. Synaxis uses the same events to manage its own data.
- Create 6.0.10 and later use the dedicated Create adapter for the Schematic and Quill, Creative placement and Schematicannon printing. Its mixins apply only when compatible Create classes are available. Photomancy and Synaxis are optional. Other mods handle their own data in Create schematics.
- Toolgun 0.3.9 and 0.4.0 use the native `.excraft` archive at 100% scale. The portable printer and vehicle containers share its placement path. This adapter requires neither Photomancy nor Synaxis.

The wand participates when enabled. Third-party mods opt in explicitly. If your constraints can be copied without extra block data or the original IDs, call `com.mikoalopex.sableclevislib.compat.BlueprintOwners.register(owner)` during initialization. Before saving and before placing, call `persist(owner, name)` in the corresponding source and destination levels. Eligible records must be persistent, active, keyed by UUID and attached at both ends to selected bodies. Ground connections, links across the selection boundary, temporary attractions and unfinished assemblies are skipped.

Copying preserves the original picks, solver anchors, movement and rotation frames, current paid-out rope length and target length. On placement, the blueprint session allocates new UUIDs for constraints and independent exclusion batches. Ordinary copies skip records with missing bodies. Vehicle containers require complete restoration of the archived records at submission. Work runs during capture, placement and printing without a continuous world scan.

A blueprint can carry up to 1024 joint requests and cleanup notices combined. Each request is limited to 1 MiB. Owner NBT is limited to 64 KiB and 32 levels per joint. Requests and metadata share a 4 MiB budget. Exceeding any export limit logs a warning on the server and omits the entire set of Clevis data. Save large structures in smaller groups.

Import checks the format, count and combined size before parsing requests, allocating UUIDs or calling the host. For unknown formats, malformed lists or excessive totals, ordinary `place` skips the Clevis section and logs one warning, including the actual and allowed totals for budget failures. Within the overall budget, a malformed or oversized record is skipped individually. Strict `restore` throws on these failures. The host must cancel the move and retain the original archive.

### Linking copied blocks to joints

Register `BlueprintOwners.register(owner, hooks)` once during setup. Implement `compat.common.BlueprintHooks` for your own block types. Each copy receives a separate `Restore` context for each owner. See `registerControlledDoors` and `linkDoor` in [Consumer.java](../../examples/consumer/src/main/java/example/clevis/Consumer.java).

1. Set owner NBT with `ref.customData(tag)`. Open stores retain it with the joint. Reads and writes copy the tag. An empty compound clears it. The optional `capture` callback edits a detached export copy. Include only fields safe to share with players. Never transfer inventories, credentials or unrestricted block entity tags.
2. In `beforeRestore`, look up `copy.joints().get(oldJointId).target()` and `copy.bodies().get(oldBodyId).target()`. The maps cover this owner's copied joints and their endpoints. Translate original plot block coordinates with `copy.mapBlock(oldBodyId, oldPosition)`. The host handles world rotation. Update the entry's `data()` here so a second copy starts from the new identifiers.

   Older copies may contain only source UUIDs and relative anchors. Their joints can still be restored. Check `copy.canMapBlock(oldBodyId)` before translating a block. Without an original plot origin the new UUID is available, but `mapBlock` throws `IllegalArgumentException`. Owners that require a position can decline that entry in `accept`. Providers can supply a verified original origin through `Destination.sourceOrigin`. Never guess an origin.
3. In `afterRestore`, the new references exist in `group.members()` under the new UUID strings. Validate the destination block, ownership and expected connection first. Register `copy.onRollback(undo)` before modifying a block or index, then set the new ID, mark the block changed and synchronize it. The library never applies arbitrary NBT to blocks.
4. Use `activated` for work requiring active handles. Compensation runs in reverse order on failure or cancellation before activation completes. After successful activation, normal removal belongs to the caller.

#### Clearing stale links and rejecting individual entries

- **One selected endpoint or a ground connection.** `captureSkipped` receives the original reference, the selected body UUID and an empty tag. Export only safe fields needed to locate the copied controller. These notices carry no physical joint request and allocate no new joint ID.
- **On placement**, `skipped(copy, source, reason, data)` receives the original joint UUID and verified endpoint mappings for the copy. This runs even for a notice-only blueprint. Match the block type and its old UUID, register `copy.onRollback(...)`, then clear the local reference on the copy. Never delete the original joint using that ID.
- **Validate each candidate** in `accept(copy, source, entry)`. This context contains just that candidate. You can remap its metadata here. Leave block changes until submission. Returning `false` or throwing on an ordinary `place` rejects only this candidate. `beforeRestore`, `afterRestore` and `activated` operate on the accepted group. Exceptions there still roll back the group.
- `copy.strict()` is true for vehicle containers and synchronous `restore`. Rejecting any required joint aborts the entire submission across owners and undoes registered cleanup. Intentionally excluded ground links only generate notices.

`SkipReason` distinguishes `GROUND`, `OUTSIDE_SELECTION`, `MISSING_ENDPOINT`, `OCCUPIED`, `INVALID` and `REJECTED`. `OCCUPIED` covers both live declarations and keys reserved by unread records. A cleanup callback requires an identifiable source UUID and at least one verifiable destination. Notification data can be empty, for example when Create's final selection is smaller than its preview.

Perform checks that must prevent container consumption during `accept`, `beforeRestore` or `afterRestore`. A later activation failure can remove copied joints and undo registered changes, but cannot rewind a completed host operation. At level shutdown, compensation must work without the closed service.

### Adding a blueprint provider

`compat.common.BlueprintFrames` and `compat.common.BlueprintJoints` are public. See `captureLinks` and `restoreLinks` in [Consumer.java](../../examples/consumer/src/main/java/example/clevis/Consumer.java). Run on the level's server thread outside physics callbacks.

1. Assign each selected plot a unique index. Pass `BlueprintFrames.relative(index, sourceId, sourceOrigin)` for each plot. The origin is the block the host treats as local zero in plot storage. The host handles body rotation.
2. Call `BlueprintJoints.captureDetailed(level, frames, data)` with a dedicated compound. Store it alongside your source mapping. Check `CaptureResult.saved()`, `skipped()`, `limitExceeded()` and `ownerRejected()`. Keep the data and run placement if `skipped()` is positive even when `saved()` is zero. Before moving originals, independently verify that the final archive contains every required key. For ordinary copies, `save` discards the result.

   The original `capture` and `SaveResult(int saved, boolean limitExceeded)` remain available. An owner veto makes `capture` throw `IllegalStateException` so the host cannot mistake a refusal for an empty selection. Use `captureDetailed` for explicit rejection status and notice counts.
3. On placement, resolve each index **and original UUID** against the host's mapping for this copy. Return `new BlueprintFrames(index, newBodyId, newOrigin)`. Only accept newly created bodies. Supply a fresh UUID for each distinct source ID. Clevis calls the allocator once per ID and reuses the result for shared batches within that placement.
4. For ordinary copies, `place` resolves mappings immediately and queues group creation. Invalid or unavailable entries can be skipped. For a move, call `restore` while the host can still roll back. It validates and submits synchronously, removing earlier groups if submission fails. On failure, undo the host placement and retain the archive. If the host cancels later, remove the returned groups. Physics activation follows at the next level flush.

### Create export and printing limits

The client writes local files. When saving a schematic with one or more physical bodies, it requests one snapshot of the selection from the server. The server considers only loaded bodies in the same dimension within 256 blocks of the player. Placement accepts only the body mapping Sable created for that placement. Create's file size setting still limits Schematic Table uploads.

Each selection supports up to 512 physical bodies. The physical portion of a Schematicannon print supports up to 65536 block positions and entities. Targets must be within 256 blocks of the cannon. The adapter uses Create's material requirements and inventory interfaces and applies Create's safe data handling to block entities. It skips blocks or entities with no valid printing material. Create prints ordinary blocks as usual.

The cannon saves progress for the physical bodies and checks the schematic content, anchor and orientation before resuming. It creates the bodies together after all materials land. Split large builds into smaller prints.

After removing the library, blueprint tools can ignore the extra constraint data. Create's own cannon cannot resume the physical part of a Clevis print. See the [player guide](PLAYER_GUIDE.md#using-blueprints-after-removing-clevis) before uninstalling and [Attribution and redistribution](ARCHITECTURE.md#attribution-and-redistribution) when modifying or distributing code.
