# SableClevisLib player guide

English · [简体中文](../zh/PLAYER_GUIDE.md)

[Getting started](#getting-started) · [Creating and editing](#creating-and-editing) · [Selection and collisions](#selection-and-collisions) · [Copying builds](#copying-builds) · [Commands and permissions](#commands-and-permissions) · [Quick reference](#quick-reference) · [Troubleshooting](#troubleshooting)

## Getting started

1. Install Sable and its dependencies as listed in the [README](../../README.md). Put the main SableClevisLib JAR in your game's `mods` folder. The `-javadoc.jar` contains developer documentation. Keep it outside the game directory.
2. To use the wand, install **LDLib2 2.2.23 or later**. The tool activates automatically. You can skip LDLib2 if you only need the library for other mods. In multiplayer, use matching versions and tool settings on the client and server.
3. To copy a build, install Create, Sable Photomancy or Create Aeronautics: Toolgun with the dependencies of your chosen tool. See [Copying builds](#copying-builds) for the steps for each tool.

The wand, command help and action messages follow your Minecraft language setting. English and Simplified Chinese are available. Other languages use English. Players on the same server can choose different languages.

### Get the wand

In Creative mode or with permission level 2, run `/clevis wand`. Look for an enchanted-looking stick named **Clevis Configurator**. Press **Tab** to open the panel. Press **Tab** again or click **Back to game** to move and look around. If another key binding uses Tab, run `/clevis ui`.

- **Pick an anchor.** Right-click to choose the point where a part connects. Sneak and right-click to cancel. To connect to ground, pick a block in the static world for one end.
- **Check your setup.** Run `/clevis env` to see tool and storage status. If the command is unavailable, check your LDLib2 version, the tool setting and your permissions.
- **Share a build.** Other players with permission can manage wand constraints. Short numbers can change after a restart. Use `/clevis id` to copy the permanent UUID.
- **Use the library alone.** Omit LDLib2 or set `enabled = false` in `config/sableclevislib-tools.toml` and restart. While the tool is off, its constraints stay inactive. Records managed by other mods through the library are unaffected.

### Make a working hinge

1. Prepare two separate moving structures. This guide calls each one a **body**. Hold the wand, press **Tab**, open **New → Connect, weld, attract** and choose **Connect**.
2. Keep **Shared pivot**. Under **Rotate**, set only **X** to **Free**. By default the hinge uses the first body's X axis. If your first pick is ground, it uses the second body's X axis. To turn around an axis perpendicular to the face you clicked, set **Rotate → Frame** to **Anchor**.
3. Click **Start picking**. Right-click the pivot, then the other body. Your second click chooses what to connect. Both bodies stay where they are.
4. Run `/clevis status`. **Running** means the hinge is ready. Without a drive, you need an external force to turn it. Run `/clevis id` to keep its UUID.

### Find a setting

| Left panel | What you can do |
|---|---|
| New | Choose **Connect, weld, attract**, **Path**, **Rope** or **Spring**. For a distance limit, choose **Connect** and open **Connect mode**. |
| Single Management | Open **Find Constraint**, then **Crosshair body** or **This dimension**. Click a record to open **Constraint Settings**. The right panel shows actions for that record. |
| Batch Management | Expand **Select Range**, **Filter & Delete** or **Collisions in Range**. |
| Tool Settings | Set **Pick Precision** or open **Display & Debug** for visual guides and performance sampling. |

### Read the settings tree

Select a path to see the groups below. Click a group name or its triangle to expand or collapse it. Light gray highlights the selected row. Scroll through long lists. Click an item to edit its value below the tree. The property heading shows which group it belongs to. Select a path segment or action to reveal its reorder and delete controls.

```text
Constraint Settings
├─ Basic Info
│  ├─ Detailed Status
│  ├─ Get UUID
│  └─ Delete This Constraint
├─ Path Geometry
│  ├─ Path Segments
│  ├─ Branches (once created)
│  └─ Attach Another Body
├─ Motion Settings
│  ├─ Move Along Path
│  ├─ Varies with Travel
│  ├─ Independent movement
│  │  ├─ Frame
│  │  └─ Movement axes, limits and lock settings
│  └─ Independent rotation
│     ├─ Frame
│     ├─ Angles & Segments
│     └─ Configured rotation axes and drives
└─ Physics Settings
   ├─ Collision
   └─ Load Adaptation
```

**Independent movement.** A straight slider lists X, Y and Z in order. Choose **Add · Move along Y** or **Add · Move along Z** to free that direction. When the slider moves only along X, expand **Lock settings** at the bottom for **Lock current position when applied** and **Auto-lock on arrival**. Once locked, choose **Resume Motion** in the same group. Path travel has its own lock under **Move Along Path**.

```text
Constraint Settings
└─ Motion Settings
   └─ Independent movement
      ├─ Frame
      ├─ Move and Limit Along X
      ├─ Add · Move along Y
      ├─ Add · Move along Z
      └─ Lock settings
         ├─ Lock current position when applied
         └─ Auto-lock on arrival
```

**Edit one draft.** Click another item to keep a number in the draft. An invalid number keeps the editor on that field. In the angle ring, click **Save to Draft** to keep the edit or **Back** to cancel it. **Undo** reverses one step. **Discard Draft** clears all pending edits. **Apply All** sends all changes for this constraint together. Apply or discard before switching records. Deleting a whole constraint and clearing an independent collision exclusion have separate confirmations. Draft undo cannot reverse them.

**Return to the game.** Close the panel to move, look around and use the wand. Tab usually takes you back to the last task. Check the selection again after changing bodies or dimensions, or if someone else deleted a record. Sneak and right-click to finish a multiple selection or cancel a pick. You can also run `/clevis cancel`. Picking in midair works only for box corners.

## Creating and editing

Choose two bodies A and B that can move separately. Make a connection with the wand, or run `/clevis new custom rx` and right-click the pivot on A, then B. Wait for **Running** before trying the commands below.

| Command | Effect |
|---|---|
| `/clevis status` | Check the current connection. |
| `/clevis id` | Copy its UUID. |
| `/clevis spin 15` | Drive rotation around X at 15 degrees per second. |
| `/clevis release rx` | Turn off the drive. The body can keep spinning under its own momentum. |
| `/clevis id <constraint-uuid>` | Find this connection again in the same dimension. |

### Choose Connect, Weld or Attract

Open **New → Connect, weld, attract**. Right-click two locations for each method. One end can be ground. Use `/clevis area scope ground` to filter for ground connections.

**Connect** keeps the parts in place. Choose a **Connect mode** and click **Start picking**.

- **Shared pivot** is the default. The first pick sets the pivot and anchor orientation. The second click selects the other end. Choose which movement and rotation axes to free separately.
- **Distance** uses two anchors and initially holds the distance between them. Both ends can rotate freely. To set a minimum and maximum distance, select the record and open **Constraint Settings → Motion Settings → Distance**.

**Weld** brings the two points together and creates a lasting connection. Pick the destination first, then the part to move. Ground always stays still.

- **Match faces** turns the faces toward each other. **Keep orientation** moves the part without turning it. **Instant align** moves it immediately. **Smooth align** uses the time you set.
- By default, the two bodies ignore each other during alignment. Other obstacles can still get in the way. **Align edges** automatically uses face centers for a face weld. Choose **Align anchors** to use a grid or your own picked points.
- The weld holds the parts temporarily and checks both position and full orientation before saving. With both parts fixed, it can stay in **Creating** indefinitely by default. Release the moving part to continue without picking again.

**Attract** pulls the parts together temporarily. Use the upper-left **Attract mode** menu to choose point, face or exact alignment, then click **Start picking**. Both bodies can move if both are free. They ignore each other's collisions during attraction. At the end they release automatically. No attraction joint remains in the save. To release sooner, open **Constraint Settings → Basic Info**, click **Release Early** and click again to confirm.

### Fixed bodies and wait times

- **Move duration** sets how long smooth alignment takes. **Max wait** starts after the move. Leave it blank or enter 0 for unlimited waiting. Enter 40 to wait up to another 2 seconds. At normal speed, 20 game ticks take about 1 second.
- An unfinished weld uses temporary positioning. You can select and remove it. If you leave the world before alignment finishes, you will need to pick the weld points again.
- **Waiting for Load** means a body needs to load. Work resumes automatically. Records in **Creating** or **Waiting for Load** are safe from failure cleanup.
- For **Failed**, select the record and check `/clevis status`. Clear the obstruction and use `/clevis retry` within 10 seconds for a non-temporary constraint. The wand removes records after 200 consecutive game ticks in **Failed**. Paused game time does not count.
- Temporary attraction follows its own release distance and timer. A normal release leaves no failure record.

### Set movement and rotation frames separately

Choose **Connect → Shared pivot** or **Weld**. Expand **Move** and **Rotate** to find a separate **Frame** for each. For an existing record, open **Constraint Settings → Motion Settings**, expand **Independent movement** and **Independent rotation**, then click **Apply All**. Connect and Weld keep separate inputs during setup.

| Frame | How the axes behave |
|---|---|
| Auto (body) | The default for rotation. Follows A, or B if A is ground. Picking the top or a side gives the same body axes. |
| Body A, Body B | Follow that body's own X, Y and Z axes. Choosing ground gives world directions. |
| World | Follows the world's X, Y and Z. World Y stays up even when the body tilts. |
| Anchor | The default for ordinary movement. X points straight out from the selected face on the base. |
| Tangent, Linked | Path options. Tangent follows the track direction. Linked follows the orientation after travel-based actions. |

For Connect, A and B follow pick order. For Weld, A is the base and B moves to it. Ground always becomes A in a weld. The picked faces still determine face and edge alignment.

**Common setups.** Leave every axis locked except those listed.

| Goal | Move | Rotate |
|---|---|---|
| Slide along world X and turn around B's own Y | World, free X | Body B, free Y |
| Hinge on A's Y regardless of which face you pick | All locked | Body A, free Y |
| Hinge perpendicular to the selected face on the base | All locked | Anchor, free X |
| Keep the hinge upright as the base tilts | All locked | World, free Y |

In the world, red, green and blue mark X, Y and Z of the selected frame. Changing the frame applies existing limits and drives in the new directions.

Choose **Custom axes** to enter X and Y direction components. If rotation is automatic, choose a specific frame first. X sets the first axis. Y orients the other two around it. Both directions need a nonzero length and must not be parallel. **Reset axes** resets only that group.

### Rotation settings for connections and welds

1. Click the rotation buttons at the top to switch between locked and free. Free all three rotation axes and lock all movement axes to let the parts turn freely around a shared point.
2. Choose X, Y or Z below the axis switches. Click **Rotation Angles & Segments**, enter the start and end angles and click **Use This Setting**. For example, −30 and 60 let the part turn 30° one way and 60° the other from its starting position.
3. To turn the part actively, enable **Drive**. Set the target angle, strength, damping and torque limit. A limit of 0 means unlimited torque. Keep the target inside any angle limits you set. Enabling a limit or drive automatically frees that rotation axis.
4. Repeat for other axes as needed. Locking an axis again clears its limit and drive. In Weld, expand **Align** to set the starting pose. Click **Start picking** for either method.

**The weld angle sets the starting pose.** Limits and drives measure zero from that pose. A freely rotating part can still turn under gravity or another force after assembly. Lock the relevant axes to keep the faces aligned.

### Angle groups and breakpoints

| Task | Where to edit rotation | How to apply it |
|---|---|---|
| New connection or weld | Expand **Rotate** and click **Rotation Angles & Segments**. | Click **Use This Setting**, then start picking. |
| Existing connection, weld or path | **Constraint Settings → Motion Settings → Independent rotation → Angles & Segments** | Click **Save to Draft**, then **Apply All**. Angles, drives and other edits go together. |

**Change one axis.** Click the axis name in the upper right and choose single-axis X, Y or Z. A single range with the start below the end leaves the other axes' independent settings intact. **Full Circle** frees this axis. **Back** cancels this edit. For translation on a regular joint, open **Motion Settings → Independent movement** and choose the **Add** row for that axis.

**Let one axis carry another.** Choose X → Y, X → Z, Y → X, Y → Z, Z → X or Z → Y. The left axis turns first and carries the right axis with it. X → Y and Y → X give different motions. The whole tree shares one axis order. Changing the order affects every segment. Changing an angle affects only the selected branch and its shared breakpoints.

**Try the example.** Start with one axis and one segment. Click the axis name in the upper right and choose **Load X → Z Example**. Select the X rows to see how the two arcs form a circle. Select each Z row to see how far Z can turn in that part of the circle.

| Main axis X | Z range as X turns | Route around the ring |
|---|---|---|
| −15° → 15° | 0° → 45° | Through 0°, a 30° arc on X |
| 15° → −15° | 0° → 60° | Through ±180°, a 330° arc on X |

**Edit angles with the mouse**

1. Click a row in the tree. The ring shows that level only. X is red, Y is green and Z is blue. The selected arc turns yellow. The rest keeps the axis color. White dots are draggable breakpoints. The in-world pick preview, movement axes and rotation axes use the same colors. Click an arc to select a segment. Use the arrow at the start of a row to show or hide its children. Scroll to browse.
2. Drag a dot in whole degrees. Hold **Ctrl** for 0.1° steps. Press **Esc** while dragging to undo that drag. The two fields outside the ring accept −180° to 180°. When editing an existing constraint with the bodies loaded, you can also see the current angle outside the ring.
3. A shared breakpoint moves both adjoining segments. Hold **Shift** before dragging to separate them. A full circle has both ends at one dot. Drag it in either direction to open the range.
4. Choose **Invert Arc** to take the other way around the ring. The 30° arc from −15° to 15° becomes a 330° arc. Enter −180° to 180° for a full circle.
5. Motion can pass through touching segments. It cannot cross gaps. The default **Reject** flags overlaps. Select **First Wins** or **Last Wins** to choose which segment controls an overlap. A shared endpoint belongs to the earlier segment unless you choose **Last Wins**.

**Split and layer segments**

- Click **Split in Two**. Both halves inherit the original child settings. Drag the shared breakpoint to move the boundary. Each group supports up to 16 segments.
- Select a segment and click **Overlay Z axis**, or the equivalent button for the next axis. If a child already exists, click its row. In the example, choose the first X segment and the Z row under it to edit just the 0° to 45° range.
- For a third axis, select a Z segment and click **Overlay Y axis**. For example, split the 0° to 60° Z range at 25°. Give the first half a Y range of 0° to 10° and the second a Y range of 0° to 40°. You can split the third axis too. If another branch uses a child axis and this one leaves it unset, the axis returns to zero here. The tree shows **Lower Level Locked**.
- Multiple segments, arcs across ±180° and linked rotations use angle groups. On a regular joint, the group replaces independent rotation limits and locks rotations outside the group. Translation stays available. First disable any drives outside the group. Removing the group leaves its axes free on a regular joint. On a path, removal locks the group's axes. You can re-enable the original independent rotations in the same section.

If Z is at 50° when X enters the first segment from the second, X can keep moving. The constraint pulls Z back within 45°. Returning to the second segment raises the limit to 60°. Without a drive or external force, raising the limit alone will not push Z to 60°.

```text
/clevis new custom rx,rz@rx:rz:reject:-15:15:0:45:15:-15:0:60
/clevis new assemble rx,rz@rx:rz:reject:-15:15:0:45:15:-15:0:60 square 0 0 reset 0
```

### Attraction modes

**Point to point** is the default. It pulls only the picked points together. The parts can rotate freely. If you pick a point away from a part’s center of mass, the pull can also turn that part.

**Face to face** brings the points together and turns the selected faces toward one another. They can still twist around the axis perpendicular to the faces. Use **Face center** for picking. With **Block center**, the clicked face sets the direction but the block centers meet, so the blocks can overlap.

**Face to face · Exact fit** automatically picks the face centers. It starts with the edges aligned, then applies **Fit angle**. Equal square faces line up at all four edges and corners at 0°, 90°, 180°, 270° or another multiple of 90°. A 45° turn deliberately offsets them. The parts hold temporarily when aligned and release automatically. Your normal pick settings return on the next ordinary pick.

```text
/clevis new attract point
/clevis new attract face
/clevis new attract exact 90
```

| Setting | Default and effect |
|---|---|
| Approach time | 20 ticks. The target distance gradually falls to zero. Enter 0 to apply the pull immediately. Mass and resistance still affect arrival time. |
| Max distance | 16 blocks between anchors. The pull cannot start outside this distance and releases if the anchors move farther apart. |
| Hold after arrival | 40 ticks once the points are within tolerance. Face alignment also needs opposing faces within 2°. Exact fit checks the full orientation including twist within 0.5°. Enter 0 to release on arrival. |
| Pull factor and Damping | 1000 and 60. Increase the pull factor for faster movement. Increase damping if the parts keep swinging. |
| Force limit | 5000 per movement axis. Enter 0 for no cap. The temporary hold after exact alignment is independent of the pulling force limit. |
| Total timeout | 200 ticks including approach and hold. The parts release even if an obstacle prevents arrival. |
| Arrival tolerance | 0.0625 blocks between the picked points. |

### Ropes and shared anchors

1. Open **New → Rope**. Enter the extra rope length and choose the winch side. A is the first pick and B is the second. Pick outward-facing surfaces to avoid burying rope segments inside blocks.
2. Open **Constraint Settings → Motion Settings → Winch and Rope Length**. Set the target length and speed, then click **Apply All**. Switching ends and stopping also take effect when applied. Changing ends preserves length, target and speed but rebuilds the segments, so the rope's bend can change briefly.
3. With the default guides enabled, reentering a world without a selection or filter automatically shows up to 5 nearby active ropes. The nearer end must be less than 256 blocks away. Enabling **Other Constraints** or changing pages uses the current list page. Select a rope to give it priority. Each rope uses up to 64 sampled points.
4. For a shared anchor, start both ropes at the center of the same face on the same block. Set both winches to A. Select the rope to shorten and run `/clevis transfer 7 1 2`. Here 7 is the other rope's short number. One rope shortens by 1 block and the other lengthens by 1 block, both at 2 blocks per second. Both resulting lengths must stay within 1–4096 blocks. Let both finish to preserve the total. Stopping one side breaks that balance. Each transfer needs a command. The anchor does not act as an automatic pulley.

### Springs

1. Open **New → Spring** and click **Start picking**. Right-click one anchor on each body. One end can be ground. The starting distance becomes the spring's rest length.
2. Select the spring. Open **Single Management → Constraint Settings → Motion Settings → Spring**. Adjust rest length, stiffness, damping and the drive cap, then click **Apply All**. More stiffness gives a stronger restoring force. More damping stops the bouncing sooner.

### Motion and angle groups on paths

1. In **New → Path**, choose the curve type and attachment position. Pick the start and end on the same base, then the moving body. For an existing path, select its record and open **Single Management → Constraint Settings**.
2. **Change the track shape.** Expand **Path Geometry → Path Segments** and select a segment. Edit endpoints or handles, choose **Change Segment Type**, add a segment after the current one or enter a percentage to split it. Click **Pick in World**, right-click a point, then press **Tab** to return. You can branch at internal junctions on an open track. Once created, expand **Branches** to switch. For a finite straight slider, first choose **Convert finite slide rail to path**. Discard the draft to cancel conversion.
3. **Move along the track.** Expand **Motion Settings → Move Along Path**. Use **Travel Drive** to set a position or speed. Choose **Free** to turn off the drive. Set **Release on Derail** to 0 to stay connected regardless of distance. With a positive value, moving farther from the track than that many blocks releases the constraint and removes its record. Pick the points again to reconnect. A position lock samples the position when you click **Apply All**. Apply again to resume motion.
4. **Turn 30° per block.** Expand **Varies with Travel**, click **Add Travel Rotation** and enter 30° per block. This angle depends on distance traveled. Travel-based offsets also belong here. A new travel rotation defaults to body axes. **Capture A**, **Capture B** and **Capture world** sample the direction once. It then moves with the whole path. You can also choose **Previous**, **Anchor** or **Tangent**. For free sideways movement, open **Independent movement → Add Lateral Movement**. By default it turns with the track. Changing its frame affects only lateral Y and Z. Travel X always follows the track.
5. **Turn even when stopped.** Open **Independent rotation → Frame** and choose **Auto (body)**, **Body A**, **Body B**, **World**, **Anchor**, **Tangent** or **Linked**. This frame updates as its reference moves. Click **Angles & Segments**, choose the axes, set ranges and save to the draft. Click an axis to configure its drive. Before switching to linked segments, disable independent rotation drives and remove any rotation around the tangent. Click **Apply All** when done.
6. **Use separate ranges on one axis.** To allow only 0° to 20° and 35° to 40° on Y, set 0° to 40°, split it in two and change only the second start to 35°. For different drives, open the drive settings of an existing independent limit, choose **Add another drive range** and edit each entry under **Independent rotation**. Ranges with different drives cannot intersect.

**Motion cannot jump across a forbidden gap.** On creation or rebuilding, the constraint chooses the interval containing the current angle, or the nearest interval if the angle lies outside all of them.

## Selection and collisions

### Pick corners in midair, include ground or select several bodies

1. Choose **Batch Management → Select Range → Box Select Two Corners**. The panel closes automatically.
2. Right-click one corner and then the opposite corner. Each pick can be on a block or in midair. For an upper corner, look up at empty space. Picking both corners on the ground makes a very thin box.
3. In empty space, the marker starts 4 blocks in front of the crosshair. Hold **Ctrl** and scroll to set a depth from 1 to 64 blocks, or use **−** and **+** in **Select Range**. The two corners can have different depths. When aiming at a block, the wand uses the current pick precision. **With the wand in your main hand, hold Ctrl and right-click to pick in midair through an obstructing block.** Release Ctrl to scroll the hotbar again.
4. Press **Tab** and open **Batch Management → Filter & Delete**. Keep **Body** and **In Range incl. Ground**. Click **Query and Open List**. If A is in the box and B is outside, the list includes A's ground connection and leaves out the link between A and B.
5. For ground connections only, cycle the scope button on the first row to **Ground**. If the box contains only the ground anchor, click **Switch to Anchor Range** and choose **Ground**. To include every connection across the boundary, choose **Either End**. Run the query again after changing filters.

**Pick bodies individually.** In **Select Range**, choose **Pick Bodies One by One**. Right-click A and B in turn. Click the same body again to deselect it. Sneak and right-click to finish, then press **Tab** to return. Starting another box or multiple selection, or choosing the whole dimension, resets the filters.

### Manage collision exclusions

For one constraint, toggle **Constraint Settings → Physics Settings → Collision** and click **Apply All**. For a batch, expand **Batch Management → Collisions in Range**. Each collision exclusion tells the game to ignore contact between a pair of bodies. Changing a regular constraint affects only that source. Other exclusions may still apply.

| Control | Scope | What remains after clearing it |
|---|---|---|
| Current record | Check the number of joint exclusions and independent batches for the pair. Toggle a regular joint directly. Preview and confirm an independent removal. | Other sources for the same pair |
| With Constraint | Set or clear exclusions on existing constraints using the selected range and filters. | The constraints, limits, drives and independent exclusions |
| Independent | Disable collisions between every pair of selected bodies, even without a joint. Undo the last batch or clear all matching batches. | Regular joints and their collision settings |

**Example.** A hinge disables collisions between a door and a vehicle body. Select both bodies and choose **Independent → Disable collisions → Confirm**. **Show collision exclusions** should now show two records. Choose **With Constraint → Restore collisions** and confirm. The hinge stays in place, and the independent exclusion still prevents contact. Clear the independent exclusion to remove the second source. Deleting the hinge directly would remove only its own exclusion.

Review and confirm bulk changes. Query again to see which sources remain. Counts include the wand's registered requests, even those waiting for bodies to load. Other mods can disable contact separately.

### Check the scope before deleting

- **One record.** Click a record in **Single Management → Find Constraint**. Under **Basic Info**, check **Get UUID** or **Detailed Status**. Click **Delete This Constraint** twice. For a regular constraint, `/clevis remove` deletes it immediately. To clear an independent exclusion, preview removal under **Physics Settings → Collision**.
- **Several records.** Open **Batch Management → Filter & Delete → Delete Matching Records**. Review the total, crossing and ground counts. To inspect individual matches, open **Single Management → Find Constraint**, check the preview list and return to the pending action. Leave the filters unchanged while reviewing it.
- **Confirmation.** Previews last 600 game ticks, about 30 seconds at normal speed. Click **Confirm** only if the count is right. Otherwise choose **Discard Preview**. Switching actions replaces the preview. A new query invalidates it. Records changed by another player may be skipped, so check the result.
- **Verification.** Query the same range again. With the default body scope and only A inside, A's ground joint should disappear and the connection from A to B outside should remain. The tool manages only records created with the wand.

### Filter and collision reference

**With Constraint** controls whether a connection's ends can hit each other. For example, a hinged door may hit its frame when contact is enabled. With collisions disabled, the two can pass through each other and the hinge still works. Other bodies are unaffected. If one end is ground, the other end can pass through terrain when contact with the static world is disabled. Restoring contact on one joint may leave other exclusions in place.

**Independent** manages collision exclusions between selected bodies without requiring an existing connection. Neither setting turns off collisions between rope segments and bodies.

| Option | Effect |
|---|---|
| Body | Tests each loaded body's bounding box against the region. A hollow body can match even when the box touches only empty space inside it. |
| Anchor | Tests the world position of each anchor. A path or rope that runs through the box only in the middle does not match. An anchor with unknown position does not count as outside. |
| In Range incl. Ground | Default. In body mode, select every moving endpoint. Ground is implicit. In anchor mode, both anchors must lie inside the box, including a ground anchor. |
| Bodies Only | Both ends must be moving bodies and both must match. |
| Either End | At least one end must match. Ground connections and links across the boundary can qualify. |
| Cross-Boundary | Exactly one of two non-ground ends must match. In anchor mode both positions must be known. |
| Ground | One end must be ground and at least one end must match. |
| Loaded in This Dimension | Clears the region and finds all wand constraints in this dimension with every non-ground body loaded. Ground always counts as available. A loaded record can still be waiting for activation. |
| Type and State | Click repeatedly to cycle choices. Generic includes custom combinations. States include Running, Waiting for Load, Failed and Creating. |
| Query and Open List | Lists the current matches. Click a record for details. |
| With Constraint → Disable collisions or Restore collisions | Preview and change contact on existing ordinary joints. Skips ropes, temporary attractions and independent exclusions. |
| Independent → Disable collisions | Creates one independent relation per selected pair. Use **Body**, either **In Range incl. Ground** or **Bodies Only**, **All Types** and **All States**. |
| Undo last batch | Immediately retracts the last batch from this session. Other batches remain. Across sessions, use the batch UUID in the record details. |
| Independent → Restore collisions | Preview and clear all independent wand batches for matching pairs. Leaves regular joints, ground and other mods' settings intact. |
| Delete Matching Records | Deletes matching wand records, including independent exclusions. To restore contact alone, use **Restore collisions** instead. |

Selecting 3 bodies creates 3 pairs. Selecting 12 creates 66. The tool limits a request to 256 pairs, so you can select up to 23 distinct bodies. It submits at most 24 pairs per step. Large numbers of pairs increase physics work. The display outlines at most 64 matching bodies. **Use the panel count for the actual total.** Stay in the dimension while the batch runs. Leaving or switching dimensions stops further submissions. You can still look up the pairs already submitted and restore collisions for them.

## Copying builds

| Goal | Tool | Before saving or printing |
|---|---|---|
| Place a copy directly | Create's Schematic and Quill or Sable Photomancy | Select the connected bodies together and wait for **Running**. |
| Build with materials in Survival | Create's Schematicannon | Keep the original schematic and cannon, supply materials and gunpowder, and load the destination chunks. |
| Copy or pack a vehicle | Toolgun 0.3.9 or 0.4.0 | Load the full vehicle and place at 100% scale. |
| Include Synaxis connections | Sable Photomancy | Keep Synaxis and the other mods used by the bodies. Each mod handles its own connections. |

### Copy with a Create schematic

1. With the **Schematic and Quill**, select the entire machine from the world. Include each connected body as a separate body. If you start inside a moving body, Sable may treat it as the schematic base. Connections to that base will then be omitted.
2. Save the file for later upload at a **Schematic Table**. If you choose immediate conversion, the server also generates a separate schematic. Wait for confirmation when saving locally. If the tool reports missing joint data, select the area again and save a fresh copy.
3. Deploy the schematic at the destination. You can rotate a schematic containing physical bodies. Mirroring is unsupported. Place directly in Creative mode or build with the Schematicannon. For older schematics missing constraint data, return to the original build and save it again.

### Print with the Schematicannon

1. Insert the deployed schematic into the cannon. Check the material list and supply materials and gunpowder. A schematic containing only physical bodies can also print.
2. The cannon prints ordinary blocks first, then fires the materials for physical bodies. The bodies and their connections appear together at the destination after the last shot lands.
3. If supplies run out, refill and resume. Leave the option to skip missing blocks off for a complete copy. If a whole body fails to print, the cannon also skips its connections.
4. To interrupt a print, pause it and keep the schematic in place. After reloading, resume the print. Reload the destination chunks first if needed. Keep the same schematic, placement and orientation throughout. Stopping, breaking the cannon or replacing the schematic interrupts progress. Materials already fired are spent. If the cannon rejects a mirrored build, retrieve the schematic, turn off mirroring and deploy again.

### Copy with Sable Photomancy

Use Photomancy's blueprint tool to select connected bodies together, save and place them. Each copy has its own connections, welds, springs, paths, ropes and collision exclusions. Edit or remove them independently. If Synaxis is installed, it handles the links it created.

### Copy or pack a vehicle with Toolgun

1. Load the entire vehicle and let its connections reach **Running**. Save a native `.excraft` blueprint with Toolgun. Clevis follows active connections to other loaded parts, including distant ones. Disabling collisions alone does not pull another vehicle into the selection.
2. Place the blueprint with Toolgun or its portable printer. You can rotate the copy. **Use 100% scale to keep Clevis connections.** Other scales place the vehicle without those connections. Use the original file to try again.
3. To move the original, use a reusable or disposable vehicle container. Check your selection first. Packing removes the original, and ground links do not travel. If a required connection is pending or the archive is incomplete, packing stops before removal. Load missing parts and let the joints settle before retrying.
4. If a packed connection cannot be read or submitted, keep the filled item. Restore the required mods and try again. Keep a backup before moving valuable machines. A successful submission still needs the physics engine to activate the joints.

### What a copy keeps

**Ground connections stay out of blueprints.** Suppose a door is hinged to a vehicle and the vehicle is fixed to ground. Copy the whole vehicle and the door stays hinged, but the copy can move. Copy just the door and it has no link back to the original vehicle. The original ground connection and hinge stay intact.

Let welds finish before saving. Temporary attractions, unfinished assemblies and failed constraints are skipped. To fix the copy to ground, pick new points at the destination.

### Using blueprints after removing Clevis

Finish any cannon prints first. Back up your world and blueprint files. Keep Sable, your blueprint mod and the other mods used by the structure. Check for mods that require Clevis before removing it.

- **Direct placement with Create in Creative mode or with Photomancy.** Both tools can read the original structure. They ignore Clevis joints, ropes and collision exclusions. Parts held up by constraints can fall or separate.
- **Toolgun.** Empty vehicle containers before uninstalling Clevis. Keep the original `.excraft` file. Using a filled container without Clevis can consume its contents without restoring the connections.
- **Create Schematicannon.** Without Clevis the cannon cannot print physical bodies or resume that portion of a job. A schematic containing only physical bodies may appear empty and the schematic item may turn blank. You can still use the file on disk for direct placement.

Keep the original blueprint files with their constraint data. To restore the connections, reinstall Clevis and place a new copy from the original file. Copies placed while Clevis was absent will not gain connections automatically.

## Commands and permissions

| Who | Available actions |
|---|---|
| Creative players or players with permission level 2 | Get a wand, query selections, and find, create, edit and delete individual shared constraints. |
| Players with permission level 2 | Also make bulk changes, manage independent collision exclusions and clear a body's or the server's wand records. |
| Authorized server console | Preview server-wide cleanup with `clevis purge` and confirm with `clevis purge confirm`. |

Players share the records created by the wand. Authorized players can clean them up after an account or UUID change. Other mods manage their own API constraints separately.

Enter one command at a time in chat. You can use `/clevis pick` for each right-click and `/clevis cancel` to end a multiple selection. **Prefix each command below with `/clevis` and a space.** Replace placeholders, including the brackets, with actual values. `<number>` is a temporary short number. UUID placeholders take the full ID. Where options are separated by `/`, enter just one.

| Command after `/clevis` | Effect |
|---|---|
| `wand`, `ui`, `pick`, `cancel` | Get the wand, open the panel, pick a point or cancel the current operation. |
| `retry`, `remove` | Retry a selected failed or waiting record, or immediately remove the selected regular record. |
| `env`, `help`, `list`, `all`, `page 2` | Show the environment, help, the current list, all records in this dimension or the second page. |
| `inspect`, `inspect <body-uuid>` | Inspect the body under the crosshair or the specified body. For a ground link, aim at the moving end. |
| `select <number>`, `prev`, `next`, `deselect` | Select a record, go to the previous or next one, or clear the selection. |
| `id`, `id <constraint-uuid>`, `status`, `links` | Copy the UUID, find an exact record, see details or inspect the shared connection group. |
| `new spring` | Start picking two spring anchors. |
| `new rope 2 b`, `winch a`, `winch b` | Create a rope with 2 blocks of slack and a winch at the second end. The other commands switch the selected rope's winch end. |
| `reel 5 1`, `stopreel`, `transfer 7 1 2` | Reel to 5 blocks at 1 block per second, stop reeling, or transfer 1 block to rope 7 at 2 blocks per second. |
| `new custom tx,ry!m=world;r=body_b` | Slide along world X and rotate around body B's Y. |
| `new custom rx:-30:60,ry` | Connect with limited X rotation and free Y rotation. |
| `new assemble none square 0 0 reset 40` | Align the faces immediately and wait up to 40 ticks after movement. Omit the final number to wait until aligned. |
| `new assemble rx:-30:60:25:500:40:1000 square 0 0 reset` | Weld with matching edges and limited X rotation. Drive to 25° with strength 500, damping 40 and a torque cap of 1000. |
| `new attract exact 90` | Fit faces exactly with 90° of extra twist. You can append the eight attraction settings. |
| `new attract face 20 16 40 1000 60 5000 200 0.0625` | Attract face to face. Replace `face` with `point` for point alignment. `new attract` alone uses the point defaults. |
| `area box`, `area multi`, `area clear`, `area loaded` | Select a box, select several bodies, clear the range or use loaded records in this dimension. |
| `area depth 6`, `area discard` | Set the midair point 6 blocks ahead or discard the current preview. |
| `area anchors`, `area scope inside / both / any / crossing / ground` | Toggle between testing anchors and bodies, or choose a scope. |
| `area kind all / fixed / rotary / free / generic / spring / rope / distance` | Select every joint type or just one. |
| `area state all / active / waiting / failed / queued` | Select every state or just one. |
| `area query`, `area relations` | Build a list of matches or a combined list of both kinds of collision exclusion. Use `list` to view it. |
| `contacts off`, `contacts on` | Disable or restore contact on the current regular constraint. |
| `area disable joint`, `area restore joint` | Preview disabling or restoring contact on existing joints. `area off` and `area on` also work. |
| `area disable independent`, `area restore independent` | Preview adding or clearing independent exclusions. Omitting `independent` has the same effect. |
| `area release <number>` | Preview clearing all independent batches for the currently selected pair. Use its short number. |
| `area delete`, `area confirm`, `area discard` | Preview deletion of matching records, confirm a preview or discard it. |
| `area undo`, `area undo <batch-uuid>` | Immediately undo the last batch or a specified batch. Check `status` on an independent exclusion for the batch UUID. |
| `sample`, `stopsample` | Start or cancel your own performance sample. A full run warms up for 20 ticks and samples for 200 ticks, about 11 seconds in total at normal speed. |

### Administrator cleanup

- **One body.** Run `/clevis inspect` first. Preview with `/clevis clearbody` and delete with `/clevis clearbody confirm`. This includes all wand constraints involving the body, even those with another end outside the selection.
- **Loaded records in this dimension.** Run `/clevis area loaded` and `/clevis area delete`. Review the result before running `/clevis area confirm`.
- **Server-wide.** Back up the world. Preview with `/clevis purge`, then run `/clevis purge confirm` to clear registered wand records in all open dimensions, including waiting and failed records. This leaves unloaded chunks alone and preserves damaged records that could not be parsed. Omit the leading slash in the server console.
- **Unread records in this dimension.** With permission level 2, run `/clevis unread` to preview the number of unreadable wand records. To discard them, run `/clevis unread confirm` as the same operator in the same dimension within 600 ticks (about 30 seconds at normal speed). Preview again if the records change or the preview expires. Waiting and failed live constraints remain intact.

Server-wide cleanup and unread cleanup first back up the affected wand stores under each dimension's `data/clevis-backups/`. A failed backup stops deletion. Other mods manage their own records. These files cover wand records only. Back up the full world before upgrading.

If an entire store cannot open, stop the server and back up the world. Verify mod versions and preserve the original `data/sableclevistest_wand.dat`. Restore that file from a backup for the same world and dimension. Restoration rolls back that dimension's wand records to the backup time.

## Quick reference

| Task | Steps |
|---|---|
| Weld | In **Connect, weld, attract**, choose **Weld**. Choose **Keep orientation** or **Match faces**, set transition time and velocity handling, then pick the two weld points. Ground stays fixed. |
| Connect to ground | Pick both ends directly, using a static block for one end. Connect uses the first point as the pivot. Weld moves only the movable body. |
| Path | Choose **Path**, curve type and attachment position. Pick the start and end on the same base, then the moving body. Edit under **Constraint Settings → Path Geometry → Path Segments**. After picking in the world, press **Tab** to review and apply the draft. Use **Motion Settings** for movement. |
| Distance | Open **New → Connect, weld, attract → Connect → Connect mode** and choose **Distance**. |
| Spring | Choose **New → Spring → Start picking** and right-click the two anchors in order. |
| Pick precision | Use **Tool Settings → Pick Precision** or run `/clevis snap free`, `/clevis snap face`, `/clevis snap center` or `/clevis snap grid 5`. |
| Visual guides | **Tool Settings → Display & Debug** controls pick previews, other constraints, trails and more. If a record is missing, click **This dimension** in the list to clear filters. |

**Rope contact with bodies.** Sable 2.0.5 exposes no public switch for this collision. A rope anchored at a block's center can push against it. Try an outward-facing surface. Neither joint nor independent collision exclusions control rope segments.

## Troubleshooting

| Symptom | What to check |
|---|---|
| No wand and no `/clevis` suggestions | Check the LDLib2 version, tool settings on both sides and permissions. Restart after changing the configuration. If commands work but Tab conflicts, use `/clevis ui`. |
| Right-click will not pick an anchor | Click **Start picking**, return to the game and right-click. Aim at an actual block except when picking box corners. Sneak and right-click to cancel. |
| A weld stays in **Creating** | Release the moving body and clear blocks obstructing alignment. With no wait limit it keeps trying. Leaving the world before completion loses the unfinished weld. |
| **Waiting for Load** | Load both endpoint areas. The constraint can recover automatically without being created again. |
| A **Failed** record disappears | Check `/clevis status` first. Fix the problem and run `/clevis retry`. Cleanup occurs after 200 consecutive failed ticks, about 10 seconds at normal speed. |
| Bodies copied without their connections | Check that both ends were selected as separate bodies, the link was running when saved and the tool is enabled. Rebuild ground links at the destination. Split large builds into smaller groups. Each blueprint holds up to 1024 Clevis records. |
| Cannon progress advances but moving parts are missing | Bodies appear together after all materials land. Check supplies, gunpowder, pause state and destination chunks. Skipping missing parts affects the result. |
| Two bodies still pass through one another after restoring collisions | Query **Batch Management → Collisions in Range**. Check **With Constraint** and **Independent** separately. Another batch or another mod may still exclude contact. |

Modpack authors distributing modified copies should review [Attribution and redistribution](ARCHITECTURE.md#attribution-and-redistribution).
