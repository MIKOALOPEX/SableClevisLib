# SableClevisLib 开发者接入指南

简体中文 · [English](../en/API.md)

[接入](#接入) · [概念与单位](#概念与单位) · [生命周期](#生命周期) · [任务索引](#任务索引) · [约束组合](#约束组合) · [错误处理](#错误处理) · [兼容性](#兼容性)

## 接入

以下示例直接调用 SableClevisLib 的 Java API。把主 JAR 放进模组项目的 `libs` 目录，命名为 `sableclevislib.jar`。在 Gradle 的 `dependencies` 中加入 `compileOnly files('libs/sableclevislib.jar')`，并配置 Sable 的编译依赖。完整配置见[示例工程](../../examples/consumer/build.gradle)。运行这些示例时，游戏中需要安装 Sable 和本库。

请按模组实际运行需要配置依赖。仅复用源码且可以独立运行时，无需将 `sableclevislib` 列为前置。若仅部分功能调用本库，可在检测到本库后再加载相应适配器。[来源署名](ARCHITECTURE.md#署名与再分发)与依赖配置相互独立。

将同一版本的 `-javadoc.jar` 关联到 IDE，可以查看每个公开类型和方法的签名、参数单位、前置条件及异常。可直接编译的完整用法见 [Consumer.java](../../examples/consumer/src/main/java/example/clevis/Consumer.java) 和[编译步骤](../../examples/consumer/README.md)。示例没有注册模组或物品。下文的代码片段分别说明独立任务，请按需选用。

## 概念与单位

| 入口 | 用途 |
|---|---|
| [NativeConstraints](../../src/main/java/com/mikoalopex/sableclevislib/core/NativeConstraints.java) | 直接提交 Sable 原生配置，在回调中操作当前句柄 |
| [Clevis](../../src/main/java/com/mikoalopex/sableclevislib/api/Clevis.java) | 组合动作，管理挂点、装配、路径、绳索、重试和持久化 |

两个入口按维度分别管理记录。创建和查询请使用同一个入口。原生回调借出的句柄仅限当前回调内使用。创建、编辑和删除须在服务端线程执行，避开物理步。不要跨维度、跨重载保存服务或原生句柄。

| 概念 | 调用约定 |
|---|---|
| 物体与地面 | 物体用 Sable 子结构 UUID 标识。地面是静态世界，使用 `null` 作为物体 UUID。两端必须位于相同维度且不能是同一物体。 |
| `Anchor` | 位置与单位四元数共同确定挂点。用 `local` 传入物体局部坐标，用 `ground` 传入世界坐标。`at` 接受存储空间中的方块坐标。`world(level)` 在物体未加载时返回空的 `Optional`。 |
| `Mount` 与 `Joint` | 前者记录用户原始选点及安装方式。后者的 `a()`、`b()` 是求解用的两个挂点。共用支点时，第二个求解挂点由第一个挂点换算而来。 |
| 长度与速度 | 距离用格，线速度用格每秒。角度默认用弧度，角速度用弧度每秒。`degrees` 方法和界面用度。 |
| 时间 | 等待与重试参数以游戏刻计，正常速度下每秒 20 刻。物理回调传入本步的秒数，不要假定一步等于一刻。 |
| 记录与句柄 | 一条组合约束只有一个键，可以管理多个原生句柄。保留键，重新进入维度后再取 `JointRef`。 |

库不检查玩家身份。请用自己的命名空间管理记录，并在处理玩家请求时自行检查权限。`owner` 用于分组，不提供访问控制。配置棒使用的 `sableclevistest:bench` 应留给工具。接入 API 无需 LDLib2。

### 声明与实现边界

用 `Joints` 工厂创建不可变的 `Joint`。声明由类型、两个挂点、`JointMotion` 和 `JointOptions` 组成。前者包含锁定、限位、驱动、导向和角度组，后者包含碰撞、负载、绳索和安装信息。修改其中一组时，另一组可以直接复用。需要原子替换一组参数时，构造完整声明后一次提交。构造器会校验类型、挂点与两组设置能否配合使用。

Javadoc 覆盖 `core`、`api`、`api.geometry`、`api.motion` 的公开类型和受保护的扩展方法，以及 `compat.BlueprintOwners` 和 `compat.common` 中的蓝图接口。`internal` 中的求解、绑定与控制器由库管理。探针的命令、网络协议、权限和界面属于工具实现。

## 生命周期

| 阶段 | 发生了什么 | 调用方怎么做 |
|---|---|---|
| `QUEUED` | 已接收声明，等待维度刷新或焊接对齐 | 同一刻内的修改会合并。创建返回不代表已经生效 |
| `WAITING` | 端点暂不可用，或同组还有物体未加载 | 保留键，等物体加载。不要把缺失端点改成地面 |
| `ACTIVE` | 绑定成功 | 可读状态或编辑。驱动、绞盘和路径仍可能在运动 |
| `FAILED` | 提交或物理控制失败 | 读取诊断，修正原因后重试或移除 |
| `REMOVED` | 声明已注销，原来的引用不能复用 | 取消相关订阅。如需再次创建，取得新引用 |

端点加载或原生场景替换后服务可重新排队。永久删除物体会注销相关约束。关闭维度时原服务释放所有运行资源，下一次进入维度需要重新打开持久存储。正常的路径越界释放和临时吸附结束不计入失败重试。

## 任务索引

| 目标 | 从哪里开始 | 示例方法 |
|---|---|---|
| 固定到世界上的一点，允许绕 Y 轴转动 | `Anchor.ground` 与 `Clevis.connect` | `groundHinge` |
| 让两面先对齐，再打开限位或驱动 | [焊接等待与重试](#焊接等待与重试) | `limitedWeld` |
| 用不同的轴控制平移和旋转 | [移动参考系和旋转参考系](#移动参考系和旋转参考系) | `independentFrames` |
| 让一根轴改变另一根轴的限位 | [旋转角度组](#旋转角度组) | `layeredRotation`、`nestedRotation` |
| 限制摆角并保留自转 | [共心圆锥限位](#共心圆锥限位) | `cone` |
| 做弹簧、收放绳索或临时贴合 | [装配与柔性约束](#装配与柔性约束) | `spring`、`cable`、`slide`、`alignFaces` |
| 沿轨道移动时叠加旋转 | [路径上的分段联动](#路径上的分段联动) | `rotatingCarriage` |
| 查找并修改已有约束 | [创建与跟踪](#创建与跟踪)、[查询与批量操作](#查询与批量操作) | `attach`、`watch`、`adjust`、`remove` |
| 接入蓝图复制 | [蓝图接入](#蓝图接入) | `registerDoors`、`openDoors`、`door`、`removeDoor` |
| 接入其他蓝图工具 | [通用蓝图接口](#接入自己的蓝图工具) | `captureLinks`、`restoreLinks` |
| 直接给 Sable 提交原生约束 | [物理步与开销](#物理步与开销) | `raw`、`adjustRaw`、`removeRaw` |

## 创建与跟踪

下面的 `level` 是当前的 `ServerLevel`，`joint` 是已经构造好的约束声明。需要持久化时，在该维度第一次提交任何记录前打开存储。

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

- `create` 要求键尚未被占用。`declare` 可创建或替换普通声明，修改已有记录可用 `ref.edit(j -> ...)`。临时吸附、尚未完成的焊接和独立禁碰有各自的修改限制。
- 记录由维度、`owner` 和 `slot` 定位。自定义字符串不能为空或仅含空白，使用 `find(key)` 查找。需要通过蓝图复制时请用 UUID 键。
- 原生约束可用 `NativeConstraints.key(namespace, uuid)` 建键，通过 `create`、`find` 和 `Link.remove` 管理。原生声明只在当前运行会话内存在。
- `snapshot(predicate)` 固定的是本次命中的成员，条目本身仍会变化。`connected(bodyUUID)` 查找任一端连接到该物体的记录，请按调用方筛选后再管理。
- 需要保留某一刻的约束参数时，在服务端线程、物理步之外调用 `JointSnapshot.capture(ref)`。快照包含当前绳长和独立禁碰批次。跨线程调用、维度服务已关闭或传入临时吸附时会抛出 `IllegalStateException`。

```java
var subscription = service.listen(change -> {
    // change.key(), first(), second(), previous(), current()
    // The first event has no previous phase. Events arrive after the level flush.
});
// Close the subscription when it is no longer needed.
subscription.close();
```

`Clevis.in(level)` 负责当前维度。单条操作返回 [JointRef](../../src/main/java/com/mikoalopex/sableclevislib/api/JointRef.java)，用 `ref.phase()` 读取 `ConstraintSet.Phase`。查询快照和连接图也使用 `phase()`。`createGroup` 返回 [JointGroup](../../src/main/java/com/mikoalopex/sableclevislib/api/JointGroup.java)，首次建立时所有成员一起成功或一起撤销。建立后，成员可独立编辑和移除。

所有 `ConstraintSet` 子类均可监听。通知在本批更新完成后发出，回调时条目可能已经进入下一状态。维度关闭会释放订阅。`membershipRevision()` 只计增删，`topologyRevision()` 还跟踪端点变化。两者都不能检测纯参数修改。

## 查询与批量操作

下例的 `a`、`b` 为两个物体的 UUID，`box` 为世界坐标下的 `AABB`。只查看一件物体时可用 `service.connected(a)`，返回值可能包含其他所有者的记录。只管理自己的约束时请先用 `service.select(owner)` 限定范围。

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

配置棒默认使用 Scope.INSIDE。bodies 要求每个非地面端的物体都在集合内，地面端没有物体 UUID。anchors 则逐个检查实际世界坐标，地面挂点也须在框内。Scope.BOTH 维持仅双体且两端均命中的含义。只需命中接地关系的任意一端时使用 Scope.GROUND。

批量操作逐项检查记录实例、原请求、加载和运行状态及禁碰来源。applied 为提交数，skipped 为已变化数，failures 为抛出参数或状态异常的记录。不保证整批事务性回滚。筛选快照不跟着物体移动，不在确认时扩大范围。按非地面端点全部已加载筛选可配合 remove() 清理当前维度。removeOwned(owner) 包含尚未加载的声明。永久删除物体会移除相关记录，临时卸载进入等待。缺少端点不能说明物体已永久删除。

## 禁碰和恢复

随约束禁碰改变已有记录的碰撞选项。独立禁碰可以在没有其他连接的两个物体之间生效。解除其中一个来源后，如果另一来源仍在生效，物体仍然不能互相碰撞。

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

requests 和 change 限定为同一维度和 owner，过滤绳索和临时吸附。更改预览、执行、过期跳过都使用原有快照机制。单条记录用 `ref.independentCollision()` 判断独立禁碰，批次 UUID 由 `CollisionGroups.batches(ref)` 或快照的 `item.exclusions()` 提供。status 汇总当前 owner 的登记请求，并非接触检测结果。

对同一调用方和物体对复用一条自由约束，关系来源随已开启持久化的声明保存。撤销部分来源时保留其他批次。独立禁碰不参与连接组。每批数量和每步预算由调用者决定。实际物理创建在刷新阶段完成，请观察状态，不能只按提交数判断是否已生效。停掉半途计划时可按 batch 撤销已经生成的部分。原生 API 可自行构造 FreeConstraintConfiguration，并在 configure 中调用 setContactsEnabled(false)。

## 约束组合

希望同一对挂点可以沿 X 移动并绕 Y 转动时，在同一个 `JointActions.of(TX, RY)` 中放开这两根轴。希望分别限制两个不同位置时，使用 `createGroup` 创建多条约束。

`Joints.combine(left, right)` 把两个通用声明的限制同时施加到同一对求解挂点上。双方的端点与顺序、平移和旋转参考系、碰撞设置、负载策略必须一致，且都不带导向控制器。锁定取并集，同轴范围取交集。因此把「只放开 X」和「只放开 Y」合并会把两轴都锁住。同轴驱动冲突、互斥范围或不同的角度组会被拒绝。

只有一侧有安装记录时沿用该记录。两侧都有时，等效选点保留左侧历史。共用支点允许同一物体上的第二次点击位置不同，点焊接允许同一点的面朝向不同。安装方式或几何冲突会产生 `mount_conflict`。请先确定一套安装信息，再构造双方的声明。

## 装配与柔性约束

[Java 示例](../../examples/consumer/src/main/java/example/clevis/Consumer.java) 中的每个方法展示一个独立操作。在下面的代码中，`a`、`b` 是两个选中的挂点，`service` 和 `owner` 沿用[创建与跟踪](#创建与跟踪)中的定义。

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

- 弹簧自然长度不能为负。绳索的当前长度和目标长度均为 1 至 4096 格，收放速度和半径必须是有限正数。每条绳只有一个绞盘端。
- JointActions.freeRotation() 一次放开三个旋转方向。rotation(axis,min,max) 打开单轴并限位，rotation(axis,range,drive) 可同时带驱动，range 或 drive 可传 null。可连用多次设置不同轴。API 角度用弧度，工具输入用度。connect 和 weld 便捷方法均默认关闭两端碰撞，最终生成一条逻辑记录。要自定义接触可继续用 Mount.bind 和 assemble。
- 立即与平滑焊接使用相同的确认步骤。达到目标后暂时锁住姿态，下一刻起检查两挂点间距不超过 1/32 格且完整朝向误差不超过 0.5 度，再放开指定方向并保存。默认持续等待，指定正数等待上限后才会因超时失败。
- Attraction 按顺序设置靠近刻数、最大挂点距离、到达后保持刻数、刚度、阻尼、力上限、总超时刻数、到达容差和是否允许两端碰撞。末尾可再传 Attraction.Mode，省略时为 POINT。用 ref.attraction() 查询临时吸附参数。超时、超距、端点失效或移除会结束。运行中可查询和移除，不能原地改为持久关节。批量编辑请先排除临时请求。临时状态不写入 Clevis 存储。
- POINT 只控制两点间距，靠近时抑制侧向摆动，目标距离为零后沿三个方向拉住选点。FACE 复用相同的位置控制，额外用一个临时通用关节对齐两个选点的局部 X 正方向，让它们在世界中相反，保留绕法向的转动。转向沿最短路径平滑过渡，至少用 2 刻避免一步翻转。距离达标且朝向偏差不超过 2 度才开始保持。移动力上限逐轴生效，不限制转向。三种模式均在松开时释放全部临时关节。
- EXACT 通过 Attraction.DEFAULT.exact(转角弧度) 设置。调用方提供两个面中心挂点，各自局部 X 轴朝外。使用与贴面焊接相同的对齐基准，附加旋转绕 A 面法向。面中心距离达标、完整朝向误差不超过 0.5 度后，有保持时间时转成一条临时固定关节，此阶段不再使用靠近拉力上限。四边重合要求方形面等大且转角为 90 度的整数倍。
- RopeTransfer.move(from, to, blocks, speed) 接收两条运行中的绳索，要求两绞盘端具有同一物体标识及相同局部位置。操作将源绳目标减短、接收绳目标加长，基于实际放绳量计算，替换原目标。调用方决定何时转移、方向与转移量。两边独立运行，一边被停用、卸载或另发命令时需要调用方协调。没有自动滑移或模拟绳钩张力的逻辑。
- `ref.ropePoints(maxPoints)` 按需采样世界坐标，绞盘选在 B 端时返回顺序也始终是从 A 到 B。

`Attraction.exact(twistRadians)` 设置精确贴合的附加转角。再次选择 `Mode.EXACT` 保留该角度，切换到点吸附或普通贴面会清零。

### 负载适配

`joint.load(LoadPolicy.of(0.5))` 按负载比的平方根调整所有驱动轴的刚度和阻尼。只调整部分轴时可用 `new LoadPolicy(0.5, 1, 1, Set.of(Joint.Axis.TX, Joint.Axis.RZ))`。前三项依次是强度、参考质量和参考转动惯量。强度范围为 0 至 1，使用 `LoadPolicy.OFF` 关闭。没有启用适配的轴保持原始增益。

### 移动参考系和旋转参考系

使用 `com.mikoalopex.sableclevislib.api.motion.AxisFrame` 分别指定两组方向。下例沿世界 X 滑动，并允许被焊接的物体绕自己的 Y 轴转动 ±30°。

```java
var motion = JointActions.of(Joint.Axis.TX, Joint.Axis.RY)
    .withMovementFrame(AxisFrame.WORLD)
    .withRotationFrame(AxisFrame.BODY_B)
    .rotation(Joint.Axis.RY, -Math.PI / 6, Math.PI / 6);
var ref = service.weld(Clevis.Key.fresh(owner), a, b, Weld.DEFAULT, motion);
```

同一份 `motion` 可交给 `service.connect` 或 `motion.between(a, b)`。修改已经建立的关节可用 `ref.edit(j -> j.withRotationFrame(AxisFrame.AUTO))`，移动方向保持原值。需要增减运动轴时，以 `JointActions.from(j)` 为起点，用 `applyTo(j)` 保留原关节上仍适用的限位和驱动。

- `ANCHOR` 是普通移动的默认值。`AUTO` 仅用于旋转，默认跟随 A 的子结构轴，A 为地面时跟随 B。`rotationChoice()` 保留自动选择，`rotationFrame()` 返回解析后的参考系。`Joints.rotary` 默认开放物体的 RX。若希望沿挂点法线旋转，显式选 `ANCHOR`。
- `BODY_A` 和 `BODY_B` 跟随对应端的本地轴，`WORLD` 固定在世界方向。连接的 A 是第一选点。焊接的 A 是基座，B 为移动端，有地面时地面始终为 A。挂点和贴面角度决定装配姿态，运动轴、限位和驱动都相对装配后的零位生效。
- `new AxisFrame(AxisFrame.Space.BODY_A, x, y)` 接收两个 `PathDefinition.Point` 方向。X 保持给定方向，Y 用于确定绕 X 的朝向，Z 按右手规则生成。零向量和共线输入会被拒绝。`Joints.combine` 要求双方使用一致的移动轴和旋转轴。
- 普通关节在移动和旋转都需要定向且两套轴不同时才分开提交，仍共享一条记录。静态轴在装配时设置，跟随运动的轴在方向发生变化时才重写。角度组、路径和锁定各自保留所需的控制。

### 旋转角度组

```java
var layers = new RotationLayers(Joint.Axis.RX, Joint.Axis.RZ, java.util.List.of(
    RotationLayers.Band.degrees(-15, 15, 0, 45),
    RotationLayers.Band.degrees(15, -15, 0, 60)
), RotationLayers.Overlap.REJECT);
var motion = JointActions.NONE.layered(layers);
var link = service.connect(Clevis.Key.fresh(owner), a, b, motion);
// Pass the motion to weld to align the selected faces first.
```

- 独立工程的 Consumer.layeredRotation 演示两种入口。主轴使用所选旋转参考系，叠加轴随主轴转动。任意两根不同的旋转轴可以组合。仅用一根轴时，child 和每个 Band 的 allow 均传 null。单组支持 1 至 16 段。可将一个分段交给下一组处理，最多使用三个不同旋转轴。
- 构造器用弧度，AngleArc.degrees 和 Band.degrees 用度数。AngleArc.reverse() 返回互补弧，wraps() 判断是否经过正负 180 度，relation() 区分分离、相接、重叠、相同。contains 和 distance 查询是否越界以及超出弧段的最小角距离。单点主轴段无效，整圈用 AngleArc.FULL。
- Overlap.REJECT 默认由示例和配置棒选用。FIRST、LAST 按列表的先后顺序选定重叠区域的叠加限位。相接不算冲突。at(angle) 查询对应段，落在空白处返回 null。component(angle) 合并相接与重叠的主轴范围，选取包含当前角度或距离最近的连续部分。
- 已匹配轴的通用关节可通过 ref.edit(j -> j.withLayers(layers)) 更新，withLayers(null) 移除。普通旋转限位和分段限位不可重复设置。驱动的请求目标保持不变，运行时按所在段限制实际目标。RotationLayers.Reader 可对相对姿态读取两根轴的实际角度。
- 一条逻辑记录有一个 UUID。固定支点、主轴整圈且无主轴驱动时可复用一个原生关节。需要分别处理主轴和随动轴时使用两个原生通用关节，无中间物体。静态单轴不需要逐物理步更新。双轴通过实际姿态更新随动坐标，只有区间变化才重写随动轴限位。

### 第三根轴与子组

```java
var sub = new RotationLayers(Joint.Axis.RZ, Joint.Axis.RY, java.util.List.of(
    RotationLayers.Band.degrees(0,25,0,10),
    RotationLayers.Band.degrees(25,60,0,40)), RotationLayers.Overlap.REJECT);
var tree = new RotationLayers(Joint.Axis.RX, Joint.Axis.RZ,
    java.util.List.of(RotationLayers.Band.branch(AngleArc.FULL,sub)),
    RotationLayers.Overlap.REJECT);
var motion = JointActions.NONE.layered(tree);
```

父组的随动轴必须和子组的主轴相同。子组的每段由自己决定最后一轴的范围。没有第三轴设置的分支使用零位。首次绑定或切换子组时选择当前所在或最近的连续区间。子组的重叠策略独立。三轴按顺序绕局部轴旋转，RotationLayers.ThreeAngles 读取同一顺序的实际角度，接近中间轴正负 90 度时优先延续上次的分解。此处第一轴和末轴的角度不再能唯一确定。三轴在双轴基础上增加一个原生通用关节。见 `Consumer.nestedRotation()`。

### 焊接等待与重试

```java
// This weld has a finite timeout. The default waits until alignment or removal.
var ref = service.weld(Clevis.Key.fresh(owner), a, b, Weld.DEFAULT.withTimeout(100))
    .retryOnFailure(2, 40);
```

- `withTimeout(100)` 允许移动结束后再等 100 个加载中的游戏刻。填 0 表示不设上限。受阻期间保持同一个临时定位，保留原目标，不重复传送。只有验证通过且正式关节建立后才写入已启用的持久化存储。未完成的焊接不能跨世界重启恢复。
- `QUEUED` 包含等待对齐。`WAITING` 表示等待端点就绪，加载后可自动恢复。发现已生效的原生关节失效时，服务也会安排重建。这些过程无需开启失败重试。
- `FAILED` 表示创建、更新、有效性检查或物理控制抛出异常。例如显式焊接超时或原生句柄创建失败。用 `ref.diagnostic()` 读取结构化原因，`ref.error()` 返回英文摘要。参数在提交前被拒绝不会产生失败记录。组合首次建立不成功时整组回滚，用 `group.failure()` 查询。
- `REMOVED` 表示已移除。主动删除、物体永久消失、吸附到期，以及超过 `joint.releaseDistance(blocks)` 设置的脱轨距离均进入此状态。脱轨时会注销键、端点索引和已保存的声明，不消耗失败重试次数。距离设为 0 时关闭脱轨释放。
- `retryOnFailure(2,40)` 在首次失败后最多再试两次，每次间隔 40 刻，恢复运行后重置次数。默认不开启，`retryOnFailure(0,0)` 关闭。该配置仅作用于本次运行中的引用，读档后由接入方按需重新设置。临时吸附和还在首次创建的组合成员不接受此设置。
- 对失败或等待加载的独立非临时记录可调用 `ref.retry()` 立即重新排队，沿用同一键并重置重试次数。`ref.remove()` 取消。配置棒只清理自己连续失败 200 刻的记录。其他调用方自行管理失败记录。

### 共心圆锥限位

独立示例的 `Consumer.cone(level, pivot, other, 30)` 同时创建自由旋转的共用支点和两点最大间距，不需要中间物体。初始中心线沿第一个选点的 X 轴。每端沿该方向取一个距支点 1 格的局部点。最大摆角 30 度对应最大间距 `2 × sin(15°) ≈ 0.517638` 格。一般情况下，两端等长时用 `2 × 臂长 × sin(最大摆角 / 2)`，摆角是中心线到边界的角度。

支点必须重合。绕臂自转不改变间距，仍然自由。两个方向分别限角无法得到同一个圆形边界。椭圆锥、独立自转限位以及支点相互平移均超出此示例。初次创建使用 `createGroup`，创建后两条记录各自运行，用返回组的 `remove()` 一起移除。

### 路径上的分段联动

```java
var path = RailPath.arc(5, 1.2);
var carriage = Joints.track(host, follower, path).withLayers(layers);
var ref = service.create(Clevis.Key.fresh(owner), carriage);
ref.edit(j -> j.hold(2));
ref.edit(Joint::resume);
```

- `layers` 可直接使用上节的 X → Z 组合。独立工程另有 `Consumer.rotatingCarriage` 的三轴示例。同一逻辑记录保存路径、旋转和驱动，沿路径行程用 TX 控制。角度组按路径的独立旋转参考轴测量，先扣除按行程安排的姿态，旋转控制与行程使用不同原生句柄。
- `withLayers` 在路径上同步放开组内轴、锁住组外轴。清空组时锁住三根旋转轴。移除正在驱动的轴前，先调用 `release(axis)`。切线旋转 `twist`、启用的独立旋转和角度组三者互斥，横向移动及按行程安排的动作可共存。路径编辑器把分段、参考轴与路径草稿一起提交，服务器按当前修订号校验。
- XY、XZ、YX、YZ、ZX、ZY 分别表示前一轴带动后一轴。所有分支共用轴顺序，第三轴可以继续拆分区间。子段缺失表示该段下级保持零位，重开时树里保留空分支。单轴只有一段且未跨越 ±180° 接缝时由工具沿用原生限位，不额外启用分段控制器。
- 保留原挂点顺序的有限直线滑轨可通过 `Joints.asTrack` 连同角度组和驱动转为路径。移动方向必须能固定到路径宿主。若 B 是地面且已有角度组，转换需要交换两端，会改变旋转顺序的含义，此时不自动转换。

### 路径上的移动与旋转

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

路径通过 `Freedoms` 保存两套参考系，也可以直接调用 `Joint.withMovementFrame` 和 `Joint.withRotationFrame`。TX 是路径行程。横向移动默认用 `TANGENT`，其他参考系会把所选 Y 轴投影到垂直轨道的平面内，只启用 TZ 时优先投影 Z 轴。参考轴与切线平行时会借用另一轴确定方向。独立旋转默认用 `AUTO`，也可选 `TANGENT` 或 `LINKED` 跟随切线或联动姿态。`twist` 专指绕切线转动，先关闭它才能换旋转参考系。每个独立旋转方向只提交一条有效通道。

`MotionPlan.Layer` 的行程动作会预先编译。`layer.inFrame(MotionPlan.Frame.BODY_B, a, b, worldA, worldB)` 记录选择时 B 的朝向。`worldA`、`worldB` 是两个挂点的世界姿态四元数，可从 `Anchor.world(level)` 返回的姿态调用 `frame()` 取得。`BODY_A` 和 `WORLD` 同样只采样一次。编译后不会实时重算几何。需要持续跟随物体时请使用独立运动。上一层、挂点和切线可直接用 `layer.inFrame(frame)` 选择 `PARENT`、`HOST` 或 `TANGENT`。

默认忽略标识、逐一比较其余参数。完全一致时保留原记录及 UUID。调用 axes.mergeIdentical(false) 后再添加，可保留多条同参记录，求解仍共享通道。仅开发者能改此设置。区间不同则分开保存，同驱动的相交区间合并求解。相交但驱动不同、同轴多条设置缺少限位时拒绝。分离的区间在建立或重建时选包含当前角度或最近的一段。中间是禁止通过的角度，无主动跨段切换。角度使用弧度。

## 物理步与开销

在原生入口，`create` 接收的工厂在建立或重建时提供新的 Sable 配置。`configure` 替换设置回调，既可作用于当前句柄，也会在重建时重放。未重写的原生设置可能保留原值。`onStep` 只保留一个回调，用 `onStep(null)` 停止。不要把回调中的句柄缓存、移除或交给异步任务。

### 临时调节 Motor

先为需要控制的轴声明驱动，等约束进入 `ACTIVE`，再从服务端线程、物理步之外发指令。可用 [Consumer.java](../../examples/consumer/src/main/java/example/clevis/Consumer.java) 的 `piston` 创建液压杆。下面三行分别演示三种操作，按需选用。

```java
piston.runtimeMotor(TX, new Joint.Drive(3.0, 1200, 80, 5000));
piston.runtimeSpeed(TX, -0.5, 1200, 80, 5000);
piston.clearRuntimeMotor(TX);
```

第一行让液压杆移到 3 格，第二行以每秒 0.5 格的目标速度收回，第三行仅恢复 TX 的原声明。目标或速度之后依次是刚度、阻尼、力或扭矩上限。上限为 0 表示不限。旋转使用弧度和弧度每秒。速度控制要求刚度大于 0，速度为 0 时保持当前目标。每个物理步只让目标领先实际位置一小段，受阻时实际速度可能降低。

指令只作用于 `Joint.drives()` 中已经声明的驱动。UUID、声明和原生句柄保持不变，指令不会把存档标记为已修改，也不会进入快照或蓝图。重复指令会跳过。声明发生变化、绑定失效或重新加载后，临时设置清除。临时控制 TX 时暂停导轨到位自动锁定。进入轨道期间、已锁定行程时以及临时吸附期间不接受指令。弹簧只接受非负长度目标。路径独立动作、绞盘和直接使用原生句柄的驱动仍由各自的控制器管理。

### 高级扩展点

需要自行管理原生句柄和提交时机时，可同时继承 `ConstraintSet<K, E>` 与 `ConstraintSet.Entry<K>`，通过集合的 `service` 按服务端维度取得实例。集合持有条目。调用 `submit` 登记键与端点，地面一端使用 `null`。同一键的后续修改使用原条目，重新排队用 `schedule`。

- 条目在 `apply` 中创建或更新句柄。由所属集合调用 `activate` 标记生效，缺少端点时调用 `waitForBodies`。需要再次提交时调用 `schedule`。
- `activate(entry, true)` 才会启用每个物理步的 `step`。静态约束传入 `false`。`valid` 负责检查现有句柄。
- `detach` 释放仍有效的句柄，应能安全重复调用。场景已销毁时，`discard` 只清空引用。调用 `retire(entry, null)` 正常移除，`onRemoved` 用于注销条目附带的资源。

自定义 `ConstraintSet.Entry` 的 `step` 返回 `ConstraintSet.StepResult`。返回 `CONTINUE` 继续运行，`APPLY` 在当前维度刷新时提交更新，`RELEASE` 在刷新时正常移除。后两种结果会暂停该条记录的后续物理步。在物理回调中直接编辑集合会抛出异常。

### 容量与运行开销

| 对象 | 限制与处理 |
|---|---|
| 角度组 | 每组 1 至 16 段，主轴与各级随动轴不能重复使用 |
| 路径 | 编译后的路径表包含 2 至 4097 个采样点。按需编译，多个装置可复用同一份不可变路径 |
| 行程动作与独立动作 | `MotionPlan` 最多 64 层，需恰好一个已启用的路径层。`Freedoms` 最多 64 项，跟随输入允许使用路径行程 TX 或已启用的其他轴，不能形成循环 |
| 独立禁碰 | 选中 N 个物体可能产生 `N × (N − 1) / 2` 对。用 `plan` 限制总量，再通过 `advance` 分刻提交 |

动态约束在物理步中更新。服务每 10 个游戏刻额外轮询最多 32 条声明，检查句柄和等待加载的端点。若总量稳定，遍历 N 条记录最多需要 `10 × ceil(N / 32)` 刻。端点加载事件可提前触发更新。图、区域查询和绳索采样按需执行。

配置棒独立管理自己的记录。玩家订阅后，服务端每 3 刻检查一次面板数据，内容未改变时跳过常规快照的序列化与发送。快照数据上限为 512 KiB。打开绳线显示时，所选绳索每刻最多采样 64 个点，其他可见绳索按面板刷新频率同步。未变化的采样会跳过发送。

## 错误处理

| 发现位置 | 处理方式 |
|---|---|
| 构造参数或同步提交 | 捕获 `IllegalArgumentException` 或 `IllegalStateException`，用 `Diagnostic.from(ex)` 分类。先修正输入或调用时机。 |
| 已提交的单条记录 | 监听进入 `FAILED` 的事件并重查引用，或读取 `ref.phase()` 和 `ref.diagnostic()`。重试次数和间隔见[焊接等待与重试](#焊接等待与重试)。 |
| 首次成组创建 | 同步校验失败可直接抛异常。已经返回组后，检查 `group.failure()` 和各成员的状态。首次建立失败会撤销整组。 |
| 批量编辑 | 分别检查 `applied()`、`skipped()`、`failures()`。重新查询变化的条目，避免重复操作已经成功的部分。 |


### 错误码和翻译

捕获参数或状态异常后，使用 `Diagnostic.from(exception)` 取得错误码 `code()`、只读参数列表 `arguments()` 和英文说明 `message()`。例如 `band_overlap` 的两个参数依次为冲突的分段编号，`occupied_slot` 的参数为被占用的槽名。外部未分类异常的代码为 `unclassified`。分支判断请使用错误码，英文说明可随文案调整。

`ref.diagnostic()` 和 `group.failure()` 在没有失败时返回 `null`，重新提交会清空条目上一次失败的信息。批量结果的 `failures()` 按 `Clevis.Key` 保存每项的诊断。工具按 `sableclevistest.error.api.<code>` 查找译文，再按顺序填入参数。没有对应译文的外部错误显示通用提示。

库的异常和日志使用英文。玩家界面的语言资源位于 [lang](../../clevisprobe/src/main/resources/assets/sableclevistest/lang/)，包括 `zh_cn.json` 和 `en_us.json`。客户端通过游戏语言系统读取界面文字，服务端按接收玩家的语言生成命令、选区和操作反馈。其他语言回退到英文。翻译时须保留命令、参数和格式占位符。

## 兼容性

### 持久化

需要在重启后恢复约束时，请在每个服务端维度首次声明约束前调用 `persist(owner, name)`。为自己的模组选择独立且稳定的所有者和存储名称。名称只能包含小写英文字母、数字和下划线，且不能为空。同一命名空间下的不同所有者要使用不同存储名称。用相同参数重复打开是安全的。

单条记录解析失败时保留原键，避免新约束覆盖。整个存储的所有者或结构不匹配时无法打开。请保留原数据并检查诊断，不要用空记录替换。持久化保存声明、绳长和禁碰批次，不保存原生句柄。不要依赖内部序列化布局或假定跨版本自动迁移。升级前备份世界，联机双方使用相同版本。

升级时可直接读取结构有效、没有格式标记的旧存储。正常保存时写入标记，无需批量转换。标记类型错误、格式未知、文件损坏或归属不符时，`persist` 会拒绝打开该存储。捕获 `IllegalStateException` 后暂停该所有者在本维度的写入，其他所有者可继续运行。不要在原文件上初始化空记录。降级前应恢复升级前的世界备份，旧版可能忽略新增字段。

在服务端线程、物理步之外使用 `JointStorage`。操作只涉及当前维度已打开的指定所有者存储，由调用方负责授权。

- `unread(service, owner)` 返回无法解析的原始键名。等待加载和运行失败的约束不在其中。
- `backup(service, owner)` 将当前存储快照写入该维度的 `data/clevis-backups/` 并返回文件名。快照包括约束、碰撞批次、自定义 NBT 和未读记录。
- `discardUnread(service, owner, selected)` 接受已确认的非空键名集合。只要有一项不再属于未读记录，或备份失败，就不会删除任何记录。成功时返回备份文件名。用法见 `Consumer.unreadSlots` 和 `Consumer.discardConfirmed`。

### 运行环境

最低依赖与可选集成见 [README](../../README.md)。调用方编译及运行时使用同一版本的主包和匹配的 Javadoc。需要条件加载时，将引用可选模组的代码隔离在独立适配器中。

### 蓝图接入

[兼容层](../../compat/src/main/java/com/mikoalopex/sableclevislib/compat/)独立编译。各适配器按需加载，复用同一套挂点换算、筛选和成组恢复逻辑。

- Sable Photomancy 1.0.1 及以上通过蓝图事件接入，Synaxis 通过同一套事件管理自己的数据。
- Create 6.0.10 及以上通过独立的 Create 兼容包接入蓝图与笔、创造放置和蓝图大炮。只在 Create 可用时应用对应的 Mixin。无需安装 Photomancy 或 Synaxis。Create 蓝图中的其他模组数据由对应模组处理。
- Toolgun 0.3.9 和 0.4.0 通过原生 `.excraft` 蓝图接入，按原尺寸恢复。便携打印机与载具容器共用同一放置流程，无需安装 Photomancy 或 Synaxis。

配置棒随工具启用。第三方模组默认不参与复制。如果你的约束可以独立复制，不依赖额外的方块数据或原来的编号，可在初始化时调用 `com.mikoalopex.sableclevislib.compat.BlueprintOwners.register(owner)`。保存和放置时，该所有者都需要先在相应维度调用 `persist(owner, name)`。仅接受以 UUID 为槽名、已生效且两端都属于选中物体的持久约束。接地、跨选区、临时吸附和未完成的装配都会跳过。

复制会保留原始选点、求解挂点、移动与旋转参考系、绳索当前放出长度及目标。放置时由蓝图会话重新分配约束和独立禁碰批次的 UUID，待物体建立后按所有者成组创建。普通复制允许跳过缺少物体的条目，载具容器要求完整提交已保存的记录。只在收集、放置和打印期间处理，不持续扫描世界。

每张蓝图内的约束请求和清理通知合计最多 1024 条，单条请求最多 1 MiB，自定义 NBT 每条最多 64 KiB、嵌套最多 32 层。请求和自定义数据合计最多 4 MiB。导出超过任一上限时会在服务端记录警告，整组 Clevis 数据跳过。请分组保存大型结构。

导入先检查格式、总条数和总字节数，再解析请求、分配 UUID 和调用映射接口。普通 `place` 遇到未知格式、列表结构损坏或总量超限时只跳过整份 Clevis 数据，服务端记录一次警告，超限时注明实际值和上限。总量合规时，单条损坏或超限只跳过该条。严格 `restore` 遇到这些问题会抛出异常，宿主应取消本次移动并保留原件。

### 让副本方块接管新约束

初始化时调用一次 `BlueprintOwners.register(owner, hooks)`，为自己的方块类型实现 `compat.common.BlueprintHooks`。每次放置、每个所有者都有独立的 `Restore` 上下文。可参考 [Consumer.java](../../examples/consumer/src/main/java/example/clevis/Consumer.java) 的 `registerControlledDoors` 和 `linkDoor`。

1. 用 `ref.customData(tag)` 设置约束附带的 NBT。已打开的存储会随约束保存它，读写均使用副本。传入空标签可清除。可选的 `capture` 回调能单独调整导出副本。只导出允许玩家获取的字段，避免复制物品栏、凭据或完整方块实体数据。
2. 在 `beforeRestore` 中，用 `copy.joints().get(旧约束UUID).target()` 和 `copy.bodies().get(旧物体UUID).target()` 获取新编号。映射覆盖本所有者本次复制的约束及其端点。用 `copy.mapBlock(旧物体UUID, 原方块坐标)` 换算物理体存储坐标，世界旋转由蓝图工具处理。在这里改写条目的 `data()`，使再次复制时使用新编号和新坐标。

   旧蓝图可能只保存了原物体 UUID 和相对挂点，约束仍可恢复。换算原方块位置前先检查 `copy.canMapBlock(旧物体UUID)`。缺少原点时仍可读取新 UUID，`mapBlock` 会抛出 `IllegalArgumentException`。确实需要方块坐标的所有者可在 `accept` 中拒绝这一条。蓝图提供者若持有可靠的原点，可通过 `Destination.sourceOrigin` 补充，不要猜测原点。
3. 在 `afterRestore` 中，用新 UUID 字符串从 `group.members()` 取到已提交的引用。先核验目标方块类型、归属及原连接，再用 `copy.onRollback(撤销操作)` 登记补偿，然后写入新编号、标记方块已修改并同步客户端。库不会把任意 NBT 灌入方块。
4. 需要物理句柄的工作放在 `activated` 中。激活完成前发生失败或取消时，已登记的操作按逆序撤销。成功激活后的正常拆除由调用者处理。

#### 清理失效配对与逐条拒绝

- **只有一端入选或另一端接地**时，`captureSkipped` 会收到原约束、选中端的物体 UUID 和一个空标签。只把定位副本控制器需要的安全字段写进去。蓝图只保留清理通知，不保存这条约束的物理请求，也不会为它分配新约束 UUID。
- **放置副本**时，`skipped(copy, source, reason, data)` 会收到原约束 UUID 和可核实的副本端点映射。即使本次没有任何约束需要重建，也会处理通知。先核对方块类型和方块上保留的旧 UUID，登记 `copy.onRollback(...)` 后再清空副本的本地配对。不要用旧 UUID 删除原件上的约束。
- **逐条校验**使用 `accept(copy, source, entry)`。这里的 `copy` 只包含该条候选。可以改写候选的 NBT，避免提前修改方块。普通 `place` 遇到返回 `false` 或校验抛错时只拒绝该条，其他有效记录继续恢复。`beforeRestore`、`afterRestore` 和 `activated` 仍按通过校验的组运行，组回调报错仍会撤销整组。
- `copy.strict()` 在载具容器和同步 `restore` 时为真。拒绝任意一条应恢复的记录都会中止整次提交，跨所有者撤销已提交的约束和已登记的清理操作。原本就应跳过的接地连接只产生通知。

`SkipReason` 区分接地 `GROUND`、选区外 `OUTSIDE_SELECTION`、端点未放置 `MISSING_ENDPOINT`、新编号被现有约束或未读记录占用 `OCCUPIED`、数据无效 `INVALID` 和调用方拒绝 `REJECTED`。缺少原 UUID 或没有可核实的副本端点时，不调用清理回调。通知数据可能为空，例如 Create 最终选区比预取范围小。

需要阻止容器消耗的校验应放在 `accept`、`beforeRestore` 或 `afterRestore`。之后的物理激活失败仍能删除副本约束、撤销已登记的改动，但无法倒退外部工具已经完成的操作。维度关闭期间执行撤销时，不能依赖已经关闭的服务。

### 接入自己的蓝图工具

公开接口位于 `compat.common`，使用 `BlueprintFrames` 和 `BlueprintJoints`。可编译示例见 [Consumer.java](../../examples/consumer/src/main/java/example/clevis/Consumer.java) 的 `captureLinks` 和 `restoreLinks`。请在对应维度的服务端线程调用，避开物理回调。

1. 为每个选中的物体分配唯一编号，传入 `BlueprintFrames.relative(index, sourceId, sourceOrigin)`。原点是蓝图工具在物体存储区中选作局部零点的方块，物体整体的旋转由蓝图工具处理。
2. 用独立的 NBT 子标签调用 `BlueprintJoints.captureDetailed(level, frames, data)`，把结果和原物体映射一起保存。检查 `CaptureResult.saved()`、`skipped()`、`limitExceeded()` 和 `ownerRejected()`。即使 `saved()` 为零，只要 `skipped()` 大于零也要保留通知并调用放置接口。收纳原件前必须另行核对成品数据是否包含所有预期键。普通复制可用不返回统计的 `save`。

   原有 `capture` 和 `SaveResult(int saved, boolean limitExceeded)` 继续可用。所有者拒绝导出时 `capture` 抛出 `IllegalStateException`，避免将拒绝误认为空选区。需要区分拒绝原因或处理清理通知时使用 `captureDetailed`。
3. 放置时，用编号和原物体 UUID 同时核对本次映射，返回 `new BlueprintFrames(index, newBodyId, newOrigin)`。只允许指向本次新建的物体。为每个不同的源 UUID 分配一个新 UUID。每次放置时，Clevis 对每个源 UUID 只调用一次分配函数，共用同一禁碰批次的记录会自动复用结果。
4. 普通复制用 `place`，当场解析映射，稍后成组创建，允许跳过无效或不可用的记录。收纳还原则在蓝图工具仍能撤销放置时调用 `restore`。它同步校验和提交，提交失败时撤销已提交的组。调用方需撤销物体放置并保留原容器数据。若之后主动取消放置，调用方还需移除返回的约束组。物理约束在下一次维度统一提交时才会激活。

### Create 的保存和施工边界

本地文件由客户端写入。保存包含至少一个物理体的蓝图时，客户端向服务端请求一次所选物体的快照，服务端仅处理同维度、在玩家附近 256 格范围内且已加载的物体。放置只接受 Sable 为本次放置创建的物体映射。蓝图台上传仍受 Create 的文件大小设置限制。

每次选择最多处理 512 个物理体。蓝图大炮的物理体部分最多处理 65536 个方块位置及实体，目标须在大炮 256 格范围内。材料使用 Create 的需求和库存接口，方块实体写入经过 Create 的安全数据处理。没有有效打印材料的方块或实体会跳过。普通方块仍由 Create 原流程打印。物理体的打印进度随大炮保存，继续前核对蓝图内容、锚点和朝向。大炮在全部材料抵达后集中生成物理体，大型结构建议分批打印。


卸载本库后，蓝图工具可以忽略附加约束数据。原生 Create 大炮无法继续本库的物理体施工。卸载前的处理步骤见[玩家指南](PLAYER_GUIDE.md#卸载-clevis-后使用蓝图)。修改和分发代码时见[署名与再分发](ARCHITECTURE.md#署名与再分发)。
