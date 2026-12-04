# AVBox 版本基线

> 记录每个已验收版本的提交、构建号、APK 指纹与交付时间。每次发版更新一行。
> 签名说明：2.02 起用 key1 签名；1.27 用 key0 签名。**key1 签的包不能覆盖安装 key0 签的包**（须先卸载 1.27）；同 key 的版本可直接覆盖安装。

## 当前版本

| 分支 | 版本 | versionCode | 提交 | 构建 run | 状态 |
|------|------|------------|------|----------|------|
| main | 2.03 | 387 | `4bc9eaf7` | 47363204757 | 已验收，2026-12-04 交付 |

## 已验收基线

### v2.03（折叠重新设计：折角放缓 ±20°、去掉纵向折、透视 3×、缺口 4dp）

- 提交：`4bc9eaf7`（折叠重新设计：折角放缓到 ±20°、去掉纵向折、透视 3×、缺口 4dp）
- 构建：run 47363204757，SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，64,094,025 字节
- SHA-256：`dacf8ed0a623f768acfe7d9a2ae92d30a4f9c8499f312b01920b197a6ce84bf1`
- 证书：key1（同上）
- 内容：折叠重新设计（Mike 说旧折叠不好看）：折角 ±38°→±20°（像华为 Mate XT 那种轻轻折过去的高级感，不大幅扭过去）；纵向折去掉（上下两排不再往反方向折，只留横向三折叠，中间朝前、两边向内折，三张贴紧成一组）；透视 cameraDistance 3.5×→3×密度（稍强，补折角放缓后的立体感）；缺口 0→4dp（一条细缝，不贴死、不留大空隙；轮播墙第二排顶距 0→4dp）。折叠仍比影廊更立体，靠“折”这个结构本身，不是靠把角度做大。影廊不动（±30°、下沉 24px、透视 4×、缺口 6dp）。折数 = 列数、1/2/3/4 列选择、分类列表页折叠墙、6 种布局、其他四种模式原样不动，都保留。
- 交付：2026-12-04


### v2.03（首页布局加折叠模式：沉浸/普通/简约/轮播/影廊/折叠；影廊立体感加强；海报列数 1-4 列可选；分类列表页也做海报墙）

- 提交：`154dcdf1`（首页布局加折叠模式：影廊立体感加强 + 海报列数 1-4 列可选 + 分类列表页也做海报墙）
- 构建：run 47352892022，SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，64,094,025 字节
- SHA-256：`2803f7baaf7df63514fb93e210e96a2fafcc73fa8fb6295833e94255dab31d8f`
- 证书：key1（同上）
- 内容：首页布局 6 种（沉浸/普通/简约/轮播/影廊/折叠；折叠是新增的第 6 种，HomeSettings.HomeLayout.Fold，值 "fold"，主题包 homeLayout 可写 "fold"，设置页 6 个布局胶囊可点选；沉浸/普通/简约/轮播原样不动）。影廊立体感加强（rotationY ±22°→±30°、透视 cameraDistance 5×→4×密度、下沉 16px→24px）。折叠比影廊更立体（倾斜 ±38°、透视 3.5×密度、纵向折上排 +16°/下排 -16°、不下沉、三张贴紧成一组；折数 = 列数：1 列一折、2 列二折、3 列三折、4 列四折）。海报列数可选（“全部分类”行、“展开”旁边 1列/2列/3列/4列小胶囊，当前列数高亮；存在 KV 里，换页、重启后还在，默认 3 列；只控制影廊/折叠海报墙每排张数）。分类列表页（点分类/“全部 >>”进的那页）在影廊/折叠模式下也做海报墙（影廊样式/折叠样式，列数跟首页走；其他模式还是普通网格）。间距收紧（透视收窄补偿：行间距按卡片宽和折角算，影廊缺口 6dp、折叠缺口 0 贴紧；轮播墙下面到“全部分类”的空 24dp→8dp；列表页纵向间距 16dp→12dp）。每张海报下面都有标题和集数（VodCard Stacked），没有大黑框，海报不重叠、前一张不盖后一张。
- 交付：2026-12-04


### v2.03（首页布局加影廊模式：沉浸/普通/简约/轮播/影廊，海报墙只在影廊里用）

- 提交：`c401b81f`（首页布局加影廊模式：沉浸/普通/简约/轮播/影廊，海报墙只在影廊里用）
- 构建：run 47332707712，SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，64,085,833 字节
- SHA-256：`5e86e5437174fcc5928bf3628ee6b64d70ec430bad7eaec6ae79422c480e2d8c`
- 证书：key1（同上）
- 内容：新增第 5 种首页布局“影廊”（HomeSettings.HomeLayout.Gallery，值 "gallery"，主题包 homeLayout 字段可写 "gallery"；设置页搜索设置里 5 个布局胶囊可点选；影廊模式分类行与顶部都做海报墙，沉浸/普通/简约/轮播原样不动）。海报墙样式（只在影廊里）：去掉大黑框（深色底条/深色渐变墙底都去掉，海报直接排在页面底色上）；海报圆角 8dp；立体感做强（rotationY ±22°、透视 cameraDistance 5×密度、下沉 16px）；每张海报下面都显示影片信息（VodCard Stacked：海报图 + 右上集数徽章 + 下方标题）；海报之间零重叠（间距 0），立体感只靠倾斜和透视。轮播模式恢复 cover-flow 原样（中间大、两边小淡、4 秒切一张）。
- 交付：2026-12-04

### v2.03（撤回鸭子图标：底部导航音乐项恢复 🎵，海报墙保留）

- 提交：`da45b9d4`（撤回：底部导航音乐项恢复 🎵（撤掉弹吉他小黄鸭图标 2b35250b），海报墙保留）
- 构建：run 47326792297，SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，64,077,641 字节
- SHA-256：`ea78f806638bdacb50a0af1ada6f602e30670b25c6cace9042ad66980d5770ad`
- 证书：key1（同上）
- 内容：Mike 2026-12-04 ~19:28 CST 说“音乐不改了”——🎵 保持原样，不换鸭子、不换音符图。撤回 2b35250b：FloatingNavBar.kt 与 MainScreen.kt 恢复成鸭子之前的样子（MUSIC 项用回 R.drawable.ic_config_music，FloatingNavBar 的 ic_music_duck tint 特判删掉），删掉 ic_music_duck.png；APK 里已无任何 ic_music_duck 引用。海报墙（PosterWall.kt、HomeCarouselLayout.kt、HomePage.kt）一动不动
- 交付：2026-12-04

### v2.03（首页轮播改海报墙）

- 提交：`3f1f3f14`（首页轮播改海报墙：透视倾斜、交错重叠、深色底，各分类共用同一套排布）
- 构建：run 47324098381，SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，64,135,041 字节
- SHA-256：`89dc23a1425d734c1b0442aead81f64955f9f579d224b621370a3f55ffcec222`
- 证书：key1（同上）
- 内容：新增 PosterWall.kt（共享海报墙组件：wallTilt/wallPoster 按位置取 rotationY -13/0/+13 度 + 奇数位下沉 12px，cameraDistance 8*密度做透视，圆角 14dp；wallBackground 深色渐变底；PosterWallPage 一页 2 排每排 3 张）；HomeCarouselLayout 的 CarouselHero 改成海报墙轮播（每页一面墙 6 张，4 秒自动切一面墙 + 圆点保留，backdrop seed 取墙面第一张海报，rec 取 12 个凑满两面墙），分区行传 posterWall=true；HomePage PartitionSection 新增 posterWall 参数（默认 false，沉浸布局不受影响），开时 Ready 行用同一套海报墙排布（深色底条、-10dp 重叠间距、wallPoster 倾斜），VodCard 点击/长按/百变控件行为不变。数据源、分类逻辑、点击跳转没动
- 交付：2026-12-04

### v2.03（搜索提速：muse 方式 + 切 py 源秒开）

- 提交：`7c15428e`（含 `d69efd3c` py 蜘蛛去全局锁、`9fb4dcb4` JS 蜘蛛去全局锁 + 直通线程池搜索；首推 9fb4dcb4 因 SearchLoader 返回类型编译失败，已修）
- 构建：run 47315054202，SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，64,077,641 字节
- SHA-256：`2c50c24a2be98981a585a17b8ddb6334be06842b87949702569c0a5aac274cfe`
- 证书：key1（同上）
- 内容：搜 sone-338 对标 muse 秒出。根因是 py/js 蜘蛛创建被全局锁串行（一个慢蜘蛛 init 堵住全部，32 个信号量全占着，18 秒空白）；muse 是锁外创建 + putIfAbsent 去重。改法：pyLoader/JsLoader 删全局 creationLock（锁外创建 + putIfAbsent 去重，慢蜘蛛不再堵其他站）；SearchLoader 新增 searchDirect（直通拿回解析后的 AbsXml，不走 Main 调度器 + EventBus 转发，null 通道只解析不投递），SearchViewModel.search() 改 async(Dispatchers.IO) 直接调 searchDirect、当场更新列表，results 更新全改 results.update 原子 CAS；翻页仍走老 EventBus 路径。缓存结论：py/js/jar 蜘蛛本来就按源缓存（ConcurrentHashMap，建一次复用，只在配置重载时清），web/hk/browser 源不缓存（便宜且可能有状态）；切 py 源慢不是没缓存，是缓存没填满——预热每轮只建 10 个、整批 15 秒就停，728 个源大半是冷的，切过去现建蜘蛛（Python 初始化 + 下载 .py + 导入）转圈，JAR 源没这一步所以秒开。改法：WarmQueue 改后台 10 worker 持续建完全部 py 源进缓存（不再 10 个/15 秒就停），切源命中缓存秒开；暂停跳过的预热取消标记，resume 时重试。搜索语义不变（仍搜全部勾选源，32 并发、单源 30 秒超时、token 校验都在）
- 交付：2026-12-04

### v2.03（建源工坊调模型改流式显示）

- 提交：`2cb0ee7d`（建源工坊调模型改流式显示：模型边写边出，不再数秒子；流式失败退回整段取）
- 构建：run 47300088285，SUCCEEDED（首推 4deff944 因字符串换行转义编译失败，已修）
- APK：`AVBox_v2.03_arm64-v8a.apk`，64,077,641 字节
- SHA-256：`cfe7f2939a7aa6e8c4609a0b24a14de07a77b00d3ab3e0de6a70113b0ac4be46`
- 证书：key1（同上）
- 内容：callChatHistory 改 stream:true 接 SSE（choices[0].delta.content 拼起来，reasoning_content 只进实时预览不进返回文本）；任务板新增 streamBegin/streamUpdate/streamEnd，模型边写边显示一行“模型在写…”（正文前 500 字 + “……”，正文没到先显示思考过程），每 400ms 最多刷新一次；“等待模型响应… Ns”心跳删掉；120 秒超时保留；流式失败或模型不支持 stream 时退回非流式整段取；调用方与返回的完整文本不变，extractJsonObject/extractCode 照常用
- 交付：2026-12-04

### v2.03（音乐源管理长按看来源）

- 提交：`1e786594`（音乐源管理：长按音源弹出源位置，可复制）
- 构建：run 47296346496，SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，64,077,641 字节
- SHA-256：`10e8b111929d9b752d6ea9d50dc7c00be145af6f3482dd4e0913122aa4873fa3`
- 证书：key1（同上）
- 内容：MusicSource 新增 sourceUrl 字段（JSONObject 序列化，老数据 optString 读空串，旧源不受影响）；链接导入记下载链接，订阅导入记订阅地址，本地导入记文件名；音源管理页每行可长按，弹对话框（标题源名，内容“源位置：<链接/文件名>”，复制进剪贴板 + toast“已复制”，取消）；老源无 sourceUrl 时从脚本头 @update_url 兜底，再没有显示“未知来源”。另含 a4e4aea8：脚本启动结果（就绪/平台/原因）也写进悬浮日志
- 交付：2026-12-04

### v2.03（日志补全：阅读与海阔失败原因进悬浮日志）

- 提交：`bfad5644`（日志补全：阅读与海阔的失败原因也写进悬浮日志）
- 构建：run 47282531987，SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，64,073,545 字节
- SHA-256：`000f5de6960ce20ba4b47bb8f1c26983a800451c22f7d25316d2afd7e3bf477f`
- 证书：key1（同上）
- 内容：阅读：章节加载失败记书名/章节/源名/真实原因（LegadoChapterProvider 原先吞掉 WebBook 异常）；小说源订阅拉取失败记 URL + HTTP 原因；Edge 朗读失败记具体原因；Legado 系统 TTS 初始化失败（只 toast 不记日志）补记 AppLog，经 DiagHook 进悬浮日志；朗读逐句 onError 同样补记。海阔：导入失败记种类 + 原因 + 输入提示；规则检验失败记具体原因；运行检测记通过/失败数 + 失败步骤原因。新 channel 为 read / miniapp（与 music 并列），无需注册，直接进导出日志
- 交付：2026-12-04

### v2.03（配置管理删音乐 tab；MF 三行全删）

- 提交：`c11412e1`（配置管理删音乐 tab；MF 引擎开关/首选音质/插件市场三行全删，装 MF 插件自动开引擎）
- 构建：run 47279027135，SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，64,073,545 字节
- SHA-256：`889d24ecbbc6c8588adae0ac59b9778c0c1783cab48b3b1267d7fdca2d0ca2b0`
- 证书：key1（同上）
- 内容：配置管理只剩点播/直播/小程序三个 tab（Music 从 visibleModes 过滤，订阅显示开关同步去掉）；音乐页只剩音源列表、三行导入、体检；MF 插件引擎开关、首选音质、插件市场三行全删——音质走默认顺序（先取高音质，没有再往下退），MF 插件照样能装（订阅/链接/本地导入自动识别）；凡是成功存入 MF 插件（importScript 单一入口，覆盖订阅/链接/本地/粘贴）就 setMusicFreeEnabled(true)，只自动开不自动关；空态提示改成点顶部「源管理」导入
- 交付：2026-12-04

### v2.03（本地文件导入修复）

- 提交：`aed667d4`（本地文件导入不再要求 ConfigManageActivity：就地注册文件选择器，🎵 音乐页也能打开）
- 构建：run 47266615620，SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，64,077,641 字节
- SHA-256：`26148c0a13efa373d6f68f7698bc303a92f61fb71d8a972081826d86d8a48a73`
- 证书：key1（同上）
- 内容：本地文件导入就地 rememberLauncherForActivityResult 注册选择器（OpenMultipleDocuments，一次多选、zip 拆 .js、单文件多脚本 splitScripts 切开），不再要求宿主是 ConfigManageActivity；配置管理页的本地配置文件导入同理；含歌词逐字标签修复（3e347242）
- 交付：2026-12-04


### v2.03（歌词逐字标签修复）

- 提交：`3e347242`（歌词逐字标签修复：解析 YRC 毫秒词标签 <起始,时长[,标志]>，不再原样显示）
- 构建：run 47264256424（attempt 2），SUCCEEDED（attempt 1 因 Chaquopy pip 拉不到 pyquery==2.0.2 失败，重跑后成功，与本次改动无关）
- APK：`AVBox_v2.03_arm64-v8a.apk`，64,077,641 字节
- SHA-256：`16dc916d504068161f921c42b1b65758644640fc7723b7c1078d600432b7e238`
- 证书：key1（同上）
- 内容：MusicLrc/LyricsParser 解析 YRC 毫秒逐字标签（<0,73,0>），歌词正常显示 + 逐字高亮；搜歌词预览与逐字标记也认 YRC 标签；含搜图修复（bc3a71db）与底部导航 🎵（ff5b38d5）
- 交付：2026-12-04


### v2.03（搜图识片修复）

- 提交：`bc3a71db`（搜图识片修复：点番号/缩略图跳正常搜索）
- 构建：run 47257277347（run 99），SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，64,077,641 字节
- SHA-256：`2063c97e36fc186c242e59360c25758c1773f6105acab8531cfd273de4092a97`
- 证书：key1（同上）
- 内容：搜图识片点番号进搜索（跳正常搜索页、搜索框填好番号自动全源搜；修了 playingCode 卡死）；含底部导航 🎵 入口（ff5b38d5）
- 交付：2026-12-04

### v2.03（音乐导入入口合并）

- 提交：`fac9dc01`（音乐导入入口合并：只留音乐源一个入口，链接/粘贴都走自动识别）
- 构建：run 47233989283（run 95），SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，64,077,641 字节
- SHA-256：`e9eacb14a6cd34fe41ec4bc92ab7727e5a3dcec056c2f1ca78d75659dcf7113b`
- 证书：key1（同上）
- 内容：音乐导入入口合并（只留音乐源一个入口，链接/粘贴都走自动识别，修了两个识别判据缺口）
- 交付：2026-12-04

### v2.03（秒播优化）

- 提交：`c803cf53`（秒播优化：Exo 跳过净化预拉 + 详情页预取 + 代理缓存干净清单 + m3u8 预载放开 + 起播缓冲 1500ms）
- 构建：run 47226403401（run 93），SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，64,073,545 字节
- SHA-256：`2ac2eabd506ac66ad3ace1be83f239bdf3ac5753816289ecc65ff123dffb3612`
- 证书：key1（同上）
- 内容：秒播优化（Exo 跳过净化预拉 + 详情页预取 + 代理缓存干净清单 + m3u8 预载放开 + 起播缓冲 1500ms）
- 交付：2026-12-04

### v2.03（wencore 移植）

- 提交：`0357916`（移植 wencore 去广告：本机过滤代理 + 新版引擎 + 硬解失败记忆 + 直连重试）
- 构建：run 47172652984（run 89），SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，63,789,926 字节
- SHA-256：`1de050e321edc7c6ca290c75e11ab55c6c642a5bd20c4c1267a67beec79e7c4c`
- 证书：key1，SHA-256 指纹 `E5:5E:B0:14:3B:03:72:C3:B9:3E:2D:BE:9C:24:36:92:55:22:C1:59:26:53:38:DA:47:0F:B8:62:40:F3:28:E1`
- 内容：Edge TTS 迁移 + wencore 移植（本机过滤代理 + 新版引擎 + 硬解失败记忆 + 直连重试）+ 音乐移植（歌手/榜单/MF 推荐/音源管理/独立歌词包/舞台重做）+ m3u8 净化修复
- 交付：2026-12-04

### v2.03（Edge TTS 迁移）

- 提交：`06aa3bd`（Edge TTS 迁新端点：api.msedgeservices.com + v2 令牌）
- 构建：run 47171868041（run 88），SUCCEEDED
- 备注：该构建的 APK 已被 run 89 的同名 release 资产覆盖（同一代码 + wencore 移植），故无独立 SHA-256 记录；小说朗读需真机验证是否出声
- 交付：2026-12-04

### v2.03（m3u8 净化修复）

- 提交：`10aed36`（修复 m3u8 净化卡死：代号同步 + 净化兜底 + 修正 basePath）
- 构建：run 47166857042（run 87），SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，63,794,294 字节
- SHA-256：`20a3dfaedd3ef7943d85526a3cf03c4308b2a6473fe7c4990989750b9b5d4203`
- 证书：key1（同上）
- 内容：音乐移植（歌手/榜单/MF 推荐/音源管理/独立歌词包/舞台重做）+ m3u8 净化修复
- 交付：2026-12-04

### v2.03（第一版）

- 提交：`37d7190`（版本号 2.03，versionCode 387）
- 构建：run 47106227862（run 78），SUCCEEDED
- APK：`AVBox_v2.03_arm64-v8a.apk`，63,604,682 字节
- SHA-256：`629ab7b78acc33491fcbcd969b4921c509bf60a33e49f8e29256a73ea8f04c2a`
- 证书：key1（同上）
- 内容：3.69–3.76（AI 去广告优化、网页去广告、麦田 NB、AI 写源修复、技能包移出内置、悬浮日志优化、贴片结构识别）
- 交付：2026-12-03

### v2.02

- 提交：`a07bf7b4`（2.02 源码，versionCode 386）
- 证书：key1（同上）
- 备注：2.02 起改用 key1 签名；1.27 用户须先卸载再装 2.02/2.03

### v1.27

- APK：`AVBox_v1.27_arm64-v8a.apk`，52,395,844 字节
- 证书：key0，SHA-256 指纹 `21:F9:91:31:78:E5:D5:A3:A6:56:29:56:5E:9B:68:EF:90:0C:11:C7:DA:32:06:2C:66:32:EC:C4:C7:AC:5F:15`
- 备注：key0 密钥库仅存一份，须妥善备份

## 构建说明

- `release.yml` 挂 push 触发：每次 push main 自动打 release 包并覆盖同名 release。
- CI 签名加固：v1 断言已改为 warning（`ae91695`，run 91 绿）——minSdk 24 的包不需要 v1（v1 只对 Android 7.0 以下有意义），v2/v3 + 证书指纹门禁 + DEX 校验仍为硬门禁。
- 发版后把本文件的新一行补上：版本、提交、构建 run 号、APK 大小与 SHA-256、证书指纹、交付时间。
