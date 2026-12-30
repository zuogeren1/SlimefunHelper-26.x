# 📦 UPDATE 1.2.3.2

- 🛠️ 同步上游 1.2.3.2（细节与完整改动以上游更新说明为准）
  - ✨ 新增 **GhostScaffold**（幽灵搭路）、**AutoDrain**（自动排液体）、**BlinkEat**（延迟进食）与 **AutoVisit**（自动巡回覆盖）模块
  - ✨ 新增 **Xaero 世界地图选区右键菜单** 联动（支持拖选区域触发自动巡回等扩展操作）与文件树全局文件选择、路径输入及删除确认
  - ✨ **GenericScreen** 支持小窗口自动等比缩放，修复缩放下提示框（Tooltip）与物品编辑器（`ItemEditScreen`）显示及列表刷新问题，并适配 Minecraft **26.4 / 26.4.1**（Vulkan）鼠标悬停坐标换算
  - 🛠️ 引入事务延迟管理框架（`TransactionDelayManager`），核心发包计时升级为单调纳秒时钟，并重写假方块幽灵手交互（`FakeBlockManager`）与鞘翅烟花滑翔、延迟切甲逻辑
  - ✨ 新增 `ItemSlowDown` 物品减速事件（含 ViaFabricPlus 防断冲刺兼容）与旧协议长矛使用模拟（`SpearEnhance`），优化自由视角（`Freecam`）输入接管、物品资源重载防冲突、音频解码失败提示以及战斗/挖掘/交互/生存各模块交互包限额与多项修复（汉化资源包更新至 560 条）

# 📦 UPDATE 1.2.3.1-fix4

- 🐛 修复睡眠模式（`SleepMode`）长时间挂机后退出/唤醒卡死（未响应）的问题：
  - 睡眠期间拦截声音字幕（`SoundAddToHudEvent`）避免持续堆积、定期清空 Minecraft `26.3+` 渲染提取器的瞬态方块队列（`transientBlockQueue`），并在唤醒前同步依赖 HUD 渲染回调计时的外部模组（如 `FlightAssistant`），防止唤醒首帧按累计刻数一次性补跑导致冻结

# 📦 UPDATE 1.2.3.1-fix3

- 🐛 修复 Minecraft **26.x** 开启睡眠模式（`SleepMode`）后内存持续飙升的内存泄漏问题：
  - 睡眠期间同步截断 `GameRenderer#extract`（避免世界与界面提取持续空转堆积渲染缓冲与 Gizmo 队列），并在每帧补齐 `fogRenderer` / `renderBuffers` 的帧尾回收以及定期清理过期虚拟渲染任务

# 📦 UPDATE 1.2.3.1-fix2

- ✨ 新增 Minecraft **26.4 / 26.4.1**（Vulkan 渲染管线）支持，一套产物同时兼容 `26.4` 与 `26.4.1`
  - 🛠️ 兼容 Sodium `0.9.4+mc26.4` 以及 26.4 系列界面、HUD、提示框与配方书渲染接口

# 📦 UPDATE 1.2.3.1-fix1

- 🐛 修复 **MineExtra** 副槽双挖失效的问题，补全双挖失败提交路径、属性切手与鬼手恢复逻辑
- 🐛 修复 **PacketMine**「落地混淆（`ground-deceive`）」配置无法保存的问题（修正旧配置迁移导致分组嵌套覆盖，之前已损坏的 `mine.yml` 启动时自动恢复）

# 📦 UPDATE 1.2.3.1

- 🛠️ 同步上游 1.2.3.1（细节与完整改动以上游更新说明为准）
  - 🛠️ 重写核心发包管理（`PacketManager`）与转头约束求解器（`RotationManager`），新增 `ViaPacket` 事件与网络连接生命周期事件
  - 🛠️ 重写 **AutoBreed** 自动繁殖（支持手动与自动模式）并增强 **MineExtra**、**PacketMine**、**QueueMine** 挖掘引擎与高版本鬼手切换模式
  - ✨ **ChestHistory** 新增「指向预览（`point-review`）」3D 容器面板，**NameTag** 支持 3D 世界平面绘制（适配 Minecraft 26.1.2 / 26.2 / 26.3 渲染管线）
  - 🛠️ 改进 **AutoTrap**、**AutoSlab**、**AutoPlate**、**TravellingControl**（新增 `FLIGHT_MOTION` 模式）、**ElytraJump**、**FireworkExtra**、**EntityLog** 与 **ConfigPreset** 配置预设
  - 🛠️ 拆分第三方模组兼容层（Xaero / Baritone / ViaVersion）接口与实现，补齐中英文语言资源条目（汉化资源包增至 555 条）
- 🐛 修复 **MineExtra** 开启「鬼手挖掘 + 起挖换手」后换回原物品触发 `ABORT / START` 无限循环的问题
- 🐛 补齐 `Velocity` 冻结模式（`module-meta.velocity-bypass-mode.freeze`）缺失的显示词条

# 📦 UPDATE 1.2.2.6-fix1

- 🐛 修复 Minecraft 26.3 下启用种子矿物透视（`SeedOre`）时因 `WorldGenerationContext` 读取空生成器海平面触发空指针而启用失败的问题

# 📦 UPDATE 1.2.2.6

- 🛠️ 同步上游 1.2.2.6（细节与完整改动以上游更新说明为准）
  - 🛠️ 重构核心旅行系统（`TravelManager`）与鞘翅控制处理器（`ElytraHandler`），修复起飞未自动切换鞘翅等问题
  - 🛠️ 重写 **MineExtra** 挖掘引擎（适配新版 Grim 反作弊），新增双挖冷却与转头相关设置，并优化假方块与方块预测同步
  - 🛠️ 将 **WorldScanner** 改名为 **BlockESP** 并重写异步方块扫描，优化交互队列（`InteractionQueue`）及 `preset` 指令预设
  - ✨ 新增 **非法划桨** 功能与 **混合鬼手** 切换模式，补齐中英文语言资源条目
  - 🐛 修复 **BoatFly** 对全部实体发包的问题
- 🐛 修复 `ClientPlayerInteractionManagerMixin` 重复声明 `simulateInteractBlock` / `simulateInteractItem` 引发的启动告警
- 🐛 修复 Minecraft 26.2 / 26.3 进入世界时 `ElytraExtra` 偶发 `Tried to access entity ID before ID assignment` 的包接收异常

# 📦 UPDATE 1.2.2.4-fix1

- 🐛 修复 Minecraft 26.3 下连续位置包被拦截导致重锤高度模拟失效的问题
- 🐛 修复开启「潜行不减速」（`NoSlowDown`）时干扰 Baritone 放置方块的问题（改为仅在原生键盘输入时生效）

# 📦 UPDATE 1.2.2.4

- 📢 说明：本分支恢复维护，并继续同步上游更新及 26.1.2 / 26.2 / 26.3 适配
- 🛠️ 同步上游 1.2.2.4（细节与完整改动以上游更新说明为准）
  - ✨ 新增 **FireworkExtra** 模块并重写鞘翅飞行与烟花控制体系，加入新版 Grim 算法（`NewGrimV1`）及 `Vanilla`/`Motion` 模式
  - 🛠️ 重写 **AutoTrade** 自动交易：支持基于职业与物品的交易清单、跳过涨价与自动关闭界面，并新增自动化交易支持
  - 🛠️ 改进生存自动补给与 **ElytraReplenish**：支持丝绸之触挖取末影箱补给、移动中继续执行补给任务、手动触发鞘翅补给快捷键，并优化经验修补与空位计算
  - ✨ **ShulkerDisplay** 潜影盒预览新增「隐藏原版显示」选项；**InfMiner** 新增「特殊掉落物」保留列表；**TextFont** 默认改回原版字体并修复快捷键与文本框输入冲突
  - 🧹 按上游重构移除内置 JsMacros 脚本桥接与字节码注入工具

# 📦 UPDATE 1.2.2.2

- 📢 说明：官方组织 `SlimefunHelperDev`（`SlimefunHelper-Backport`）已正式支持 Minecraft 26.1 与 26.3，**本分支将于本版发布后停止更新**
- 🛠️ 同步上游 1.2.2.2（细节与完整改动以上游更新说明为准）
  - ✨ 新增本地资源目录扩展：可直接将资源放到 `slimefunhelper/assets/` 下自动挂载为资源包，支持通过 `!!assets openfolder` / `!!assets reload` / `!!assets play` 加载和播放自定义音效
  - ✨ 新增 **BatchMiner**、**InfMiner** 与 **MoveTimer** 模块，交互辅助重写为 **InteractTweaks**（支持 Tweakeroo 风格自动交互配置与 `!!interact` 指令）
  - 🛠️ 重写 **EnchantHelper** 自动附魔、**CraftHelper** 特殊合成（烟花火箭、烟火之星渐变、复制旗帜、复制/扩展/锁定地图、复制成书、下界合金升级）、**AutoOpenScreen** 自动打开容器、**KitReplenish** 套装补给、生存工具/经验修补与 **ElytraReplenish** 鞘翅补给
  - 🛠️ 改进多行文本与列表配置编辑器、内置命令与 `SoundNotify` 测试/暂停控制，适配 Baritone 与 Minecraft 26.1.2 / 26.2 / 26.3

# 📦 UPDATE 1.2.2.1-fix1

- ✨ 恢复 Minecraft 26.3 下地牢预测（`FeatureLabel`）的主世界地形与战利品推算能力
- 🐛 修复 Minecraft 26.3 下 `ItemDisplay` 药水状态精灵贴片不出图的问题（药水、药水箭、装填药水箭的弩及谜之炖菜）
- 🐛 修复 Minecraft 26.3 下地表与下界废弃传送门结构及战利品预测偏差
- 🐛 修复 `SoundNotify` 提示音在开放局域网联机时触发注册表同步校验的问题（改为客户端本地播放）

# 📦 UPDATE 1.2.2.1

- 🛠️ 同步上游 1.2.2.1（细节与新增功能/修复以上游更新说明为准）
- 🛠️ 完成 `1.2.2.1` 全部功能与透视（Xray）对 Minecraft 26.1.2 / 26.2 / 26.3 的适配，并随包提供汉化资源包 `SlimefunHelper-zh_cn-1.2.2.1.zip`（补齐本版新增模块与透视词条，适配 26.1.2–26.3 格式）
- 🛠️ 为 Sodium 矿透钩子增加缺失检测：未安装 Sodium 时自动走原版渲染路径，不会启动崩溃
- 🐛 修复未安装 Xaero 小地图但使用第三方航点接管扩展时，`XaeroHelper` 误报「已检测到 Xaero 小地图」的问题
- ⚠ 26.3 已知边界：地牢预测（`FeatureLabel`）暂不生效，降级返回空结果且不报错（`StructureLabel` 结构与战利品预测在 26.3 仍可正常运行）
- ⚠ 26.3 已知边界：`ItemDisplay` 药水状态精灵贴片暂不出图（不崩溃）
- ⚠ 矿透已知边界：使用 Fabric 渲染 API 自定义模型渲染的特殊方块不参与矿透（Indigo 旧注入点已在 26.x 移除，不再单独适配）

# 📦 UPDATE 1.2.1.3-fix4

- 🐛 修复退出世界时移动包用空 level 查实体导致的空指针（被吞成一行日志，没有堆栈）
- 🐛 修复创造模式破坏方块不保留原版冷却：按住左键时每 tick 都能破一块

# 📦 UPDATE 1.2.1.3-fix3

- 🐛 修复 26.3 下开启 NoFall（懒惰模式）或 Flight 时会被服务端按非法移动包踢出的问题

# 📦 UPDATE 1.2.1.3-fix2

- ✨ 支持 Minecraft 26.3：渲染管线、输入层、网络包与物品组件按新版重做，StructureLabel 的战利品预测也可选 26.3

# 📦 UPDATE 1.2.1.3-fix1

- 🐛 修复主菜单（本次启动还没进过世界）打开带物品图标的界面会崩：自动附魔、实体白名单、附魔表、刷怪蛋等配置界面现在能正常打开，图标也能正常显示
- 🐛 修复某些环境下（通常是同时装了别的模组）启动即崩：玩家列表同步处的注入解析失败

# 📦 UPDATE 1.2.1.3

- 🛠️ 同步上游 1.2.1.3：新增 BoatFly、SkyRender、AutoEnchant、RemoteCommand 四个模块，并带上配置快照、实体高亮、AutoSteal 改写、放置点预测修正等上游改动，细节以上游更新说明为准
- ✨ 26.1.2 补齐上游新功能的移植：实体高亮与 SkyRender 的自定义天空颜色 / 贴图在两个版本都可用
- ✨ 本地字体：支持加载任意 ttf，缺字自动回落原版字形
- ✨ `HandView`：手部变换、挥手速度、发光壳层与边框
- 🐛 修复末地挖掘失败时的 `AbstractMethodError` 崩溃（#1）
- 🐛 修复部分情况下启动崩溃（物品模板读取数据组件）
- 🐛 修复宿主版本带 `-fix` 后缀时插件被误判为「要求更高版本」而拒绝加载
- 🐛 修复实体「正在使用物品」状态读取缺失，物品栏不同步修正失效
- 🐛 修复末地天空颜色调制不生效
- 🐛 修复 ClickGui 模块组自动排版会重置手动摆放的位置
- ⚠ 末地天空在 Boss 雾生效期间（末地有龙）原版整段不绘制天空，此时任何天空颜色都不会生效，与原版一致

# 📦 UPDATE 1.2.1.1

- 🛠️ 同步上游 1.2.1.1（配置体系、界面、渲染与结构预测等大改，功能变化以上游更新说明为准）
- 🐛 修复实体追踪位置、切换快捷栏槽位两类事件在同步后没有生产端、相关开关失效的问题
- 🐛 修复自动进食的两个开关无效（左键按住进食、副手进食）
- 🐛 修复鬼手档位、双挖「原版行为」两个开关没有接上配置
- 🐛 补回图腾叠加层的隐藏开关
- 🐛 补回四组搬家配置的迁移
- 🐛 战利品预测支持 26.2
- 🐛 修复 ClickGui 模块组自动排版：按本行最高列换行，新分组不再压进展开的列里
- 🛠️ Conflux 地图联动、定位栏坐标反推移入独立插件 SlimeFunHelper+（更新见该插件的 CHANGELOG；旧配置值首次加载时自动迁移）
- 🛠️ 移除「远程交互」里的桶类实验功能
# 📦 UPDATE 1.0.1.0-upstream.1.1.7.2

- ✨ 玩家列表（NameList）新增「定位栏坐标反推」：用定位栏方位角 + 自身移动的视差反推看不见的玩家坐标
  - ✨ 观测点最小二乘求解（默认要求方位跨度 ≥1°、基线 ≥16 格），行显示 `~[x, z] d:距离 ±σ n=采样数`
  - ✨ σ 为估算误差的保守上界（σ ≈ 距离 × 0.5° / sin 跨度，并计入观测点滞后）：跨度为 19° 时约 ±160 格，2° 时可达数千格，据此判断结果可否使用
  - ✨ 采样数为当前参与解算的观测条数，可直接看出这组解是「刚够」还是「攒厚了」
  - ✨ 阈值、观测有效期（默认 1200 刻）可配；另有「定位栏反推调试日志」输出每个点的样本数/跨度/基线/σ
  - 🛠️ 换世界（含换维度）时作废已有观测，避免跨维度旧数据参与解算
  - 🛠️ 数据超过 3 秒没刷新（对方潜行/下线/解算被门槛挡住）时在行上标 `+Ns`，避免把旧值当实时值看
  - ⚠ 只能反推水平坐标（定位栏不含 Y）；距离越远精度越低：**沿方位接近不产生新观测**，要横向绕行把跨度做大，σ 才会降下来
  - ⚠ 服务端把非玩家实体加进定位栏时也会被反推（显示为 `?短UUID`）；列表条目超过上限时会先截掉这些反推行

# 📦 UPDATE 1.0.0.0-upstream.1.1.7.2

- ✨ 新增 ConfluxMapHelper 模块：conflux-map 全屏地图右键菜单支持自定义指令、补全与复制坐标
  - ✨ 右键菜单新增「前往坐标」条目，一键发送 `/!!travel to <坐标>`
  - ✨ 小地图与全屏地图可渲染已加载区块边界（颜色可配）与旅行目标标记
  - ✨ 旅行目标同步为 conflux 路径点 `[SFH] Travel`，到达或取消后自动删除
  - ✨ 小地图缩放支持 0.1~8 任意值（`minimap-blocks-per-pixel`，0 = 跟随 conflux）
- 🛠️ 右键条目并入 conflux 原生菜单，外观与原生条目一致，点击后执行并关闭菜单
- 🛠️ 区块边界线改为均匀 1px 连续轮廓（同向合并 + 像素去重，消除接点重影）
- 🛠️ 版本号改用 `1.<大版本>.<小版本>.<修正>-upstream.<上游版本>`
- 🐛 修复聊天合并在第三方替换聊天列表实现时抛 `ClassCastException` 崩溃
- 🐛 修复 26.2 进世界时预测器读取未分配实体 id 导致的崩服
