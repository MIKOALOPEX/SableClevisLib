# SableClevisLib 项目结构与打包

简体中文 · [English](../en/ARCHITECTURE.md)

[源码分层](#源码分层) · [发布文件](#发布文件) · [适配层边界](#适配层边界) · [构建与开发运行](#构建与开发运行) · [署名与再分发](#署名与再分发)

玩家和调用 API 的模组都使用同一个主 JAR。安装条件见 [README](../../README.md)，调用约定见 [API 指南](API.md)。

## 源码分层

以下目录省略了 Java 包名前缀。

```text
SableClevisLib/
├─ src/main/
│  ├─ java/…/sableclevislib/
│  │  ├─ SableClevisLib.java       主模组入口
│  │  ├─ core/                     原生约束和生命周期
│  │  ├─ api/                      约束组合、查询、装配和持久化
│  │  │  ├─ geometry/              曲线、路径定义和拼接
│  │  │  └─ motion/                参考系、运动计划和路径跟踪
│  │  └─ internal/                 绑定、驱动及运动控制器
│  └─ resources/META-INF/          主模组信息
├─ compat/src/main/java/…/compat/
│  ├─ Integrations.java            检查可选依赖并注册适配器
│  ├─ BlueprintOwners.java         允许参与蓝图复制的所有者
│  ├─ common/                     双端筛选、挂点换算和成组恢复
│  │  ├─ BlueprintJoints.java     蓝图导出与恢复入口
│  │  ├─ BlueprintCodec.java      记录编解码、格式与容量校验
│  │  ├─ BlueprintHooks.java      所有者回调、坐标映射与撤销
│  │  └─ JointPlacement.java      逐条验证、分组提交与失败回滚
│  ├─ photomancy/                 Photomancy 保存与放置事件
│  ├─ create/                     Create 蓝图与蓝图大炮
│  │  ├─ mixin/                   蓝图与笔、导出、读取、创造放置和大炮
│  │  ├─ PrinterData.java         仅在本次放置或大炮初始化期间读取附加数据
│  │  ├─ QuillNetwork.java        本地保存时取得所选物体的约束
│  │  ├─ CreateJoints.java        绑定蓝图内的临时物体标识
│  │  ├─ CannonPlan.java          材料清单和打印顺序
│  │  ├─ CannonJob.java           发射、暂停和断点续建
│  │  └─ CannonAssembly.java      生成物理体并恢复组内约束
│  ├─ toolgun/                    载具蓝图、选区与容器检查
│  └─ AdapterGate.java            可选 Mixin 的版本检查
├─ clevisprobe/
│  ├─ src/main/java/               工具入口、命令、权限和服务端处理
│  ├─ src/main/resources/          工具模组信息和中英文语言文件
│  ├─ src/client/java/             界面、选点和世界渲染
│  └─ build.gradle                 编译工具及客户端代码
├─ docs/                           玩家和开发者文档
│  ├─ zh/                          简体中文版指南
│  └─ en/                          英文版指南
├─ examples/consumer/              独立编译的 API 调用示例
├─ build.gradle                    主库与兼容层编译、成品打包
├─ settings.gradle                 注册工具子工程
└─ gradle.properties               游戏、模组和依赖版本
```

### 从请求到物理步

1. 调用方在服务端维度上取得 `Clevis` 或 `NativeConstraints`，提交约束。配置棒先做权限与选点检查，再通过同一套公开 API 提交请求。
2. `ConstraintSet` 登记键和两端物体，合并同一条目的更新。`PhysicsWorld` 在维度 tick 末尾分发更新。组合层由 `internal` 建立所需的原生约束，Core 通过 `NativePair` 管理对应句柄。
3. 仅需要持续控制的条目参与物理步。回调返回继续、更新或释放请求。集合在物理步结束后统一处理变更，再通知订阅者。
4. 物体临时卸载时保留声明。物理场景被替换时丢弃旧引用，禁止继续调用旧句柄。维度关闭时释放服务。开启持久化的所有者下次打开存储时恢复声明。

Core 不引用动作组合、界面或蓝图模组。配置棒的通用代码与客户端代码分开编译，服务端命令、存储和网络校验不能引用客户端源码集。兼容层在主库之后编译，主库不需要知道哪种蓝图工具已安装。

## 发布文件

| 文件 | 用途 |
|---|---|
| `sableclevislib-<version>.jar` | 放入游戏的 `mods` 目录，也是调用方的编译依赖 |
| `sableclevislib-<version>-javadoc.jar` | 构建时与主包一同生成。可在 IDE 中关联，或解压后打开 `index.html`。不放入游戏 |

主 JAR 包含以下部分。

| 内容 | 打包位置 | 启用条件 |
|---|---|---|
| 主库 `sableclevislib` | 主 JAR | 安装符合要求的 Minecraft、NeoForge 和 Sable |
| 蓝图兼容层 `compat` | 独立源码集编译，类文件直接放入主 JAR | 分别检测 Sable Photomancy、Create 和 Toolgun，按需加载对应适配器 |
| 配置棒 `sableclevistest` | 主 JAR 的 `META-INF/jarjar/` 下内嵌工具 JAR | LDLib2 2.2.23 或更高版本且工具开关开启，默认开启 |

Sable 是必需的外部依赖。LDLib2、Create、Toolgun、Sable Photomancy 和 Synaxis 由玩家按需安装。Synaxis 可以与本库共用同一份 Photomancy 蓝图，双方分别保存和恢复自己的记录。安装本库的蓝图适配器无需额外下载文件。

游戏启动时会读取内嵌工具的模组信息。缺少合适的 LDLib2 或关闭工具开关时，工具不注册物品、命令和持续更新的事件处理器。工具的持久记录也不会自动打开。蓝图适配器独立检测各自的依赖，不依赖配置棒界面。

## 适配层边界

**共用逻辑**　`BlueprintOwners` 允许模组主动登记可复制的所有者。`compat/common` 按选中端点查找候选记录、转换挂点、为副本分配新标识并按所有者成组恢复。它只处理双端都在选区内的活动持久约束。接地、跨区和临时约束留在原场景。带回调的所有者可以为接地和跨区连接留下只含定位信息的清理通知。普通复制先逐条校验再成组提交，载具容器对所有应恢复的记录统一提交或撤销。

`BlueprintHooks` 将约束及端点映射交给对应的所有者。`JointGroup.coordinate` 统一处理首次激活和失败撤销，无需常驻的逐刻监听。`JointRef.customData` 单独保存自定义数据，临时 Motor 指令只保留在当前物理绑定中，绑定替换时清除。

维度存储和蓝图子标签各自维护独立的格式标记，与模组版本号无关。两者都接受结构匹配的无标记数据，先检查标记再读取内容。`JointData` 保护存储免遭覆盖，`JointStorage` 负责显式备份和按键清理。`BlueprintCodec` 在分配 UUID 前检查格式、记录数量和数据大小。普通复制允许单条拒绝，载具容器在提交阶段要求整组成功。这些操作只在读取、保存、放置或显式维护时运行。

**Sable Photomancy**　`compat/photomancy` 接收保存和放置事件。Synaxis 使用自己的事件处理代码，Clevis 不解释或改写它的记录。

**Create**　`compat/create` 负责蓝图与笔、蓝图台相关文件、创造放置和蓝图大炮。启动时由 `AdapterGate` 判断是否应用注入，`Integrations` 在相同版本条件下注册快照请求。

[Mixin 配置](../../compat/src/main/resources/sableclevislib.create.mixins.json)只针对 Create 的五个类。客户端通过蓝图与笔取得服务端的约束快照，导出时写入单独的附加数据，读取时复用 Create 已经打开的文件。创造放置和大炮分别在物理体创建后恢复约束。通用打印器、Sable 和原版结构模板均无需本库注入。

**Toolgun**　[五个 Mixin](../../compat/src/main/resources/sableclevislib.toolgun.mixins.json) 仅对 Toolgun 0.3.9 和 0.4.0 生效。未安装或版本不匹配时跳过该适配器。

| 目标类 | 接入点 |
| --- | --- |
| `NativeBlueprintCaptureService` | 限定收集范围，原生压缩前写入独立的 Clevis 数据。 |
| `ConnectedSubLevelCollector` | 仅在收集时将已加载的相邻物体加入原队列。删除操作沿用原范围。 |
| `ContainerCaptureService` | 开始收纳和原有的定期复核使用相同选区。 |
| `PortableStructureContainerItem` | 移除原件前校验准备写入的物品，放出时要求完整提交。 |
| `NativeBlueprintPlacementService` | 在仍可原生回滚时将原物体映射到本次新建的物体。便携打印机复用这个入口。 |

适配器按端点查找连接，不增加后台扫描、客户端数据包或区块加载票。方块数据、物品操作、收纳凭据和物体回滚仍由 Toolgun 管理。检查覆盖到约束提交，无法保证后续物理激活或进程崩溃后的恢复。

各工具沿用原有的结构数据。Clevis 约束不向方块列表添加占位方块或实体，读取时无需加载 Clevis 的 Java 类型。没有安装本库时，结构仍由原蓝图工具处理，附加约束不会生效。大炮打印物理体和断点续建依赖本库。

## 开发者接入边界

- **原生约束**通过 [NativeConstraints](../../src/main/java/com/mikoalopex/sableclevislib/core/NativeConstraints.java) 提交给 Sable。Core 负责管理句柄和物理步，不依赖配置棒或兼容层。
- **组合约束**通过 [Clevis](../../src/main/java/com/mikoalopex/sableclevislib/api/Clevis.java) 创建和管理。[JointSnapshot](../../src/main/java/com/mikoalopex/sableclevislib/api/JointSnapshot.java) 提供通用快照与成组恢复，包含当前绳长和独立禁碰批次。`internal` 中的运行实现由库维护。
- **蓝图复制**由 [compat](../../compat/src/main/java/com/mikoalopex/sableclevislib/compat/) 处理保存和放置。Create、Toolgun 和 Photomancy 的类型只在各自适配器中使用。公共接口不依赖这些模组。配置棒默认参与，第三方模组可通过 `BlueprintOwners.register(owner)` 登记自己的持久约束。
- **工具权限**由 [clevisprobe](../../clevisprobe/) 管理。其他模组可以直接使用库 API，并自行决定玩家权限。

## 构建与开发运行

使用 JDK 21 和仓库里的 Gradle Wrapper。从项目根目录执行以下命令。Windows 下将 `./gradlew` 换成 `.\gradlew.bat`。

| 命令 | 结果 |
|---|---|
| `./gradlew build` | 编译主库、兼容层和工具，检查语言键，生成主包和 Javadoc 包，输出到 `build/libs/` |
| `./gradlew :javadocJar` | 单独生成开发者参考文档。HTML 首页在 `build/docs/javadoc/index.html` |
| `./gradlew runClient` | 启动开发客户端，使用 `run/client/` |
| `./gradlew runServer` | 启动开发专用服务器，使用 `run/server/` |
| `./gradlew checkJavaFormat` | 检查 Java 格式，不写文件 |
| `./gradlew formatJava` | 使用项目指定的 Google Java Format AOSP 风格整理源码 |

依赖版本和仓库见 [gradle.properties](../../gradle.properties)、[主构建脚本](../../build.gradle)和[工具构建脚本](../../clevisprobe/build.gradle)。编译时的 Sable 与 LDLib2 版本可以高于最低运行要求。运行门槛只决定是否加载，不能保证未来版本的接口保持不变。

- **编译**　兼容层额外使用 Create、Ponder、Photomancy 和 Toolgun。Gradle 默认从声明的仓库解析依赖。使用自备 JAR 时可通过 `-PphotomancyJar=<文件路径>` 或 `-PtoolgunJar=<文件路径>` 覆盖对应依赖。这些第三方模组不打入发布包。
- **运行**　两个开发任务从源码集加载库、兼容层和工具，并引入 Sable 和 LDLib2。不要向开发目录重复安装本库或内嵌工具。要调试某种蓝图，请在对应运行目录的 `mods/` 下安装该蓝图模组和它所需的其他依赖。
- **验证调用方**　[独立示例](../../examples/consumer/README.md)只引用成品 JAR 和外部编译依赖。它不注册游戏内容，也不会被打入主包。
- **维护文档**　公开签名、单位、参数限制和异常以同一版本的 Javadoc 为准。构建会检查 Javadoc 结构与引用。任务示例放在 [API 指南](API.md)，游戏内步骤与故障排查放在[玩家指南](PLAYER_GUIDE.md)。

## 署名与再分发

本项目采用 [MIT 许可](../../LICENSE)，原作者为 **MIKOALOPEX**。个人使用者、整合包作者和独立开发者都可以复用、修改、分发或出售本项目的代码。**注明出处无需将 SableClevisLib 列为必装前置。** 是否需要单独安装本库，取决于你的模组运行时是否调用它。

无论免费分发还是付费出售修改版，随本项目的副本或其实质性部分保留 `Copyright (c) 2026 MIKOALOPEX` 和 MIT 许可声明，即已满足署名要求。最简单的做法是随包附上原 `LICENSE`。也可以把这两项声明放入随包提供的第三方许可文件，无需在游戏界面、模组列表或发布页重复标注。

如需在源码、标题栏、模组介绍或致谢中简短说明出处，可使用以下文字。随包仍需保留上述声明。

> 基于 SableClevisLib，原作者 MIKOALOPEX。

主包、内嵌工具和 Javadoc 包都在 `META-INF/LICENSE` 中包含项目许可。Gradle Wrapper 使用[单独的 Apache 2.0 许可](../../gradle/wrapper/LICENSE)。
