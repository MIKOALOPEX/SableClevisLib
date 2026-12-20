# SableClevisLib 开发者接入指南

把 SableClevisLib 成品 JAR 放进模组项目的 `libs` 目录，命名为 `sableclevislib.jar`。在 Gradle 的 `dependencies` 中加入 `compileOnly files('libs/sableclevislib.jar')`，并配置 Sable 的编译依赖。完整配置见[示例工程](../examples/consumer/build.gradle)。运行时在游戏中安装 Sable 和本库。依赖本库的模组请在自己的 NeoForge 元数据中声明 `sableclevislib` 为必需依赖。

| 入口 | 用途 |
|---|---|
| [NativeConstraints](../src/main/java/com/mikoalopex/sableclevislib/core/NativeConstraints.java) | 直接提交 Sable 原生配置，在回调中操作当前句柄 |
| [Clevis](../src/main/java/com/mikoalopex/sableclevislib/api/Clevis.java) | 组合动作，管理挂点、装配、路径、绳索、重试和持久化 |

两个入口按维度分别管理记录。创建和查询请使用同一个入口。原生回调借出的句柄仅限当前回调内使用。创建、编辑和删除须在服务端线程执行，避开物理步。API 的距离单位是格，角度默认使用弧度，带 `degrees` 的方法使用度数。

库不检查玩家身份。请用自己的命名空间管理记录，并在处理玩家请求时自行检查权限。`owner` 用于分组，不提供访问控制。配置棒使用的 `sableclevistest:bench` 应留给工具。接入 API 无需 LDLib2。

### 声明与实现边界

用 `Joints` 工厂创建不可变的 `Joint`。声明由类型、两个挂点、`JointMotion` 和 `JointOptions` 组成。前者包含锁定、限位、驱动、导向和角度组，后者包含碰撞、负载、绳索和安装信息。修改其中一组时，另一组可以直接复用。需要原子替换一组参数时，构造完整声明后一次提交。构造器会校验类型、挂点与两组设置能否配合使用。

接入方可以依赖 `core` 和 `api` 的公开类型。`internal` 中的求解、绑定与控制器由库管理。探针的命令、网络协议、权限和界面属于工具实现。

## 1　创建、定位与跟踪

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

create 拒绝重复键，declare 可替换。身份由维度、owner、键组成。自定义字符串键可用 find(key) 查询。slot 不能为空或仅含空白。NativeConstraints.key(namespace, uuid) 可给原生约束建键，配合 create、find 和 Link.remove 使用。原生声明属于当前运行会话。完整快照用 snapshot(predicate)，单体查询用 connected(bodyUUID)，按调用方筛选后再管理。

```java
var subscription = service.listen(change -> {
    // change.key(), first(), second(), previous(), current()
    // The first event has no previous phase. Events arrive after the level flush.
});
// Close the subscription when it is no longer needed.
subscription.close();
```

`Clevis.in(level)` 负责当前维度。单条操作返回 [JointRef](../src/main/java/com/mikoalopex/sableclevislib/api/JointRef.java)，用 `ref.phase()` 读取 `ConstraintSet.Phase`。查询快照和连接图也使用 `phase()`。`createGroup` 返回 [JointGroup](../src/main/java/com/mikoalopex/sableclevislib/api/JointGroup.java)，首次建立时所有成员一起成功或一起撤销。建立后，成员可独立编辑和移除。

所有 ConstraintSet 子类均可监听。维度关闭时释放订阅，关闭服务不等同于逐条永久删除。membershipRevision 只计增删，topologyRevision 还跟踪端点变化。参数更新才需要重读具体记录。

## 2　查询、统计与批量操作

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

## 3　禁碰和恢复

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

## 4　装配、旋转与绳索

[Java 示例](../examples/consumer/src/main/java/example/clevis/Consumer.java) 中的每个方法展示一个独立操作。在下面的代码中，`a`、`b` 是两个选中的挂点，`service` 和 `owner` 沿用第一节的定义。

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

var spec = new RopeSpec(6, 6, 1, 0.125, RopeSpec.End.B);
var rope = service.create(Clevis.Key.fresh(owner), Joints.rope(a,b,spec));
// Change the winch end while keeping the current rope length.
rope.edit(j -> j.rope(j.rope().winch(RopeSpec.End.A)));
```

- JointActions.freeRotation() 一次放开三个旋转方向。rotation(axis,min,max) 打开单轴并限位，rotation(axis,range,drive) 可同时带驱动，range 或 drive 可传 null。可连用多次设置不同轴。API 角度用弧度，工具输入用度。connect 和 weld 便捷方法均默认关闭两端碰撞，最终生成一条逻辑记录。要自定义接触可继续用 Mount.bind 和 assemble。
- 立即与平滑焊接使用相同的确认步骤。达到目标后暂时锁住姿态，下一刻起检查两挂点间距不超过 1/32 格且完整朝向误差不超过 0.5 度，再放开指定方向并保存。默认持续等待，指定正数等待上限后才会因超时失败。
- Attraction 按顺序设置靠近刻数、最大挂点距离、到达后保持刻数、刚度、阻尼、力上限、总超时刻数、到达容差和是否允许两端碰撞。末尾可再传 Attraction.Mode，省略时为 POINT。用 ref.attraction() 查询临时吸附参数。超时、超距、端点失效或移除会结束。运行中可查询和移除，不能原地改为持久关节。批量编辑请先排除临时请求。临时状态不写入 Clevis 存储。
- POINT 只控制两点间距，靠近时抑制侧向摆动，目标距离为零后沿三个方向拉住选点。FACE 复用相同的位置控制，额外用一个临时通用关节对齐两个选点的局部 X 正方向，让它们在世界中相反，保留绕法向的转动。转向沿最短路径平滑过渡，至少用 2 刻避免一步翻转。距离达标且朝向偏差不超过 2 度才开始保持。移动力上限逐轴生效，不限制转向。三种模式均在松开时释放全部临时关节。
- EXACT 通过 Attraction.DEFAULT.exact(转角弧度) 设置。调用方提供两个面中心挂点，各自局部 X 轴朝外。使用与贴面焊接相同的对齐基准，附加旋转绕 A 面法向。面中心距离达标、完整朝向误差不超过 0.5 度后，有保持时间时转成一条临时固定关节，此阶段不再使用靠近拉力上限。四边重合要求方形面等大且转角为 90 度的整数倍。
- RopeTransfer.move(from, to, blocks, speed) 接收两条运行中的绳索，要求两绞盘端具有同一物体标识及相同局部位置。操作将源绳目标减短、接收绳目标加长，基于实际放绳量计算，替换原目标。调用方决定何时转移、方向与转移量。两边独立运行，一边被停用、卸载或另发命令时需要调用方协调。没有自动滑移或模拟绳钩张力的逻辑。
- 工具未选中记录且处于默认首页时，按两端距离每约 20 刻刷新附近绳索，最多 5 根。所选绳索每刻取样，其他可见绳索每 3 刻取样，每条最多 64 点。变化才发线段，客户端按前后帧插值。绞盘 B 反转原生挂接顺序，ropePoints 的对外顺序始终从 A 到 B。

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

### 普通动作、连接与焊接的分段旋转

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

### 焊接等待、失败与重建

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
- XY、XZ、YX、YZ、ZX、ZY 分别表示前一轴带动后一轴。所有分支共用轴顺序，第三轴可以继续拆分区间。子段缺失表示该段下级保持零位，重开时树里保留空分支。普通单段未跨界时由工具沿用原生限位，不额外启用分段控制器。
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

## 5　物理步与开销

### 高级扩展点

需要自行管理原生句柄和提交时机时，可同时继承 `ConstraintSet<K, E>` 与 `ConstraintSet.Entry<K>`，通过集合的 `service` 按服务端维度取得实例。集合持有条目。调用 `submit` 登记键与端点，地面一端使用 `null`。同一键的后续修改使用原条目，重新排队用 `schedule`。

- 条目在 `apply` 中创建或更新句柄。由所属集合调用 `activate` 标记生效，缺少端点时调用 `waitForBodies`。需要再次提交时调用 `schedule`。
- `activate(entry, true)` 才会启用每个物理步的 `step`。静态约束传入 `false`。`valid` 负责检查现有句柄。
- `detach` 释放仍有效的句柄，应能安全重复调用。场景已销毁时，`discard` 只清空引用。调用 `retire(entry, null)` 正常移除，`onRemoved` 用于注销条目附带的资源。

自定义 `ConstraintSet.Entry` 的 `step` 返回 `ConstraintSet.StepResult`。返回 `CONTINUE` 继续运行，`APPLY` 在当前维度刷新时提交更新，`RELEASE` 在刷新时正常移除。后两种结果会暂停该条记录的后续物理步。在物理回调中直接编辑集合会抛出异常。

### 运行开销

动态约束在物理步中更新。服务每 10 个游戏刻额外轮询最多 32 条声明，检查句柄和等待加载的端点。若总量稳定，遍历 N 条记录最多需要 `10 × ceil(N / 32)` 刻。端点加载事件可提前触发更新。图、区域查询和绳索采样按需执行。

配置棒独立管理自己的记录。玩家订阅后，服务端每 3 刻检查一次面板数据，内容未改变时跳过常规快照的序列化与发送。快照数据上限为 512 KiB。打开绳线显示时，所选绳索每刻最多采样 64 个点，其他可见绳索按面板刷新频率同步。未变化的采样会跳过发送。

## 6　语言和存储

### 错误码和翻译

捕获参数或状态异常后，使用 `Diagnostic.from(exception)` 取得错误码 `code()`、只读参数列表 `arguments()` 和英文说明 `message()`。例如 `band_overlap` 的两个参数依次为冲突的分段编号，`occupied_slot` 的参数为被占用的槽名。外部未分类异常的代码为 `unclassified`。分支判断请使用错误码，英文说明可随文案调整。

`ref.diagnostic()` 和 `group.failure()` 在没有失败时返回 `null`，重新提交会清空条目上一次失败的信息。批量结果的 `failures()` 按 `Clevis.Key` 保存每项的诊断。工具按 `sableclevistest.error.api.<code>` 查找译文，再按顺序填入参数。没有对应译文的外部错误显示通用提示。

库的异常和日志使用英文。玩家界面的语言资源位于 [lang](../clevisprobe/src/main/resources/assets/sableclevistest/lang/)，包括 `zh_cn.json` 和 `en_us.json`。客户端通过游戏语言系统读取界面文字，服务端按接收玩家的语言生成命令、选区和操作反馈。其他语言回退到英文。翻译时须保留命令、参数和格式占位符。

### 持久化

需要在重启后恢复约束时，请在每个服务端维度首次声明约束前调用 `persist(owner, name)`。为自己的模组选择独立且稳定的所有者和存储名称。无法读取的记录会保留原键，避免被新约束覆盖。更新前请备份世界，联机双方请安装相同版本。
