# 家机锁 · 架构与已知坑（给接手审查的 AI / 人）

> 包名 `com.as.jiajilock`　版本 `2.7.3`（versionCode 207030）　minSdk 26 / targetSdk 30
> 5 个 Activity（Main / Stats / Onboard / MdPage / Wake）
> + 4 个 Service（Lock / Tracker / Guard / ReviveJob）+ 2 个 BroadcastReceiver（Lock / Perm）
> + 一个本地 HTTP 服务（HttpApi，默认关）
> 所有数据只在本机，无联网上传（唯一出站是「检查更新」拉 GitHub API）

---

## 1. 文件职责

| 文件 | 行数级 | 职责 |
|---|---|---|
| `MainActivity.java` | 3000+ | 全部 UI：5 个 tab（锁定/通知/控制台/规则/设置）、子页、弹窗、首次引导、检查更新 |
| `TrackerService.java` | 1600+ | **计时核心**：1 秒轮询、前台识别、跨天重置、超额冻结、心跳、空档补算、通知面板 |
| `LockService.java` | 800+ | 全屏遮罩：倒计时、口令、强制充电/强制使用任务、到点闹钟 |
| `PermReceiver.java` | 630 | **13 个广播通道**（读 6 + 控制 7），HTTP 也复用这里的 `exec()` |
| `HttpApi.java` | 700+ | 本地 HTTP：登录 Cookie、Token 三档、SSE 事件流、内置网页面板 |
| `AppRepo.java` | 1700+ | 三个 SharedPreferences 的全部读写、额度、冻结记录、成就、日志 |
| `StatsActivity.java` | 760+ | 统计页：环形占比（今日/本周/本月）+ 24 小时分时波形 + 每日柱线；数据来自 `tot:*` 与 `files/hist/yyyyMMdd.txt` |
| `OnboardActivity.java` | 500+ | 强制初启动：模式选择 + 权限清单（3 页）。未完成时 `TrackerService` 拒绝启动、控制台跳这里 |
| `MdView.java` / `MdPageActivity.java` | 600 / 200 | 极简 Markdown 渲染（标题/列表/代码/表格/折叠）+ 通用文档页（缓存优先，后台拉远程） |
| `WakeActivity.java` | — | 透明空页唤醒进程；第三通道 `--es act` 直接交给 `PermReceiver` |
| `UpdateSvc.java` / `GitHub.java` | — | 检查更新、下载校验（包名 + versionCode + 签名 SHA-256）、远程文档地址 |
| `SelfTest.java` / `Slider.java` / `LockIcon.java` | — | 自测入口、滑条控件、应用图标缓存 |
| `ConsoleUI.java` / `AppPages.java` | 700 / 800 | 控制台、应用列表页 |
| `Glyphs.java` / `WaveView.java` | — | 自绘控件（Badge / Toggle / ModeSlider / 进度条 / 波纹） |
| `GuardService.java` / `ReviveJobService.java` | — | `:guard` 守护进程、Job 复活 |
| `LockReceiver.java` | — | 旧版 `com.as.jiajilock.lock/unlock` 广播兼容 |
| `ShizukuBridge.java` | — | Shizuku 调用：常驻 shell（`shellRun`）+ 一次性 `exec` |
| `Guide.java` | — | 首次进入控制台的分步指引（蒙版挖洞 + 箭头） |
| `WarnPopup.java` | — | 超额前的小卡片 |

## 2. 数据存放（三个 SharedPreferences）

| 名字 | 存什么 |
|---|---|
| `jiajilock_apps` | 设置、额度 `limit:<pkg>`、额度锁 `limlock:<pkg>`、成就 `ach_*`、日志 `log`(环形 200)、用户偏好、`upd_state/upd_note` |
| `jiajilock_prefs` | chatID、广播入口/动作、HTTP token/口令、等级 `mode`、任务 `task_*` |
| `jiajilock_state` | 今日统计 `tot:<pkg>`+`tot_day`、当前前台 `cur_*`、`suspended` 集合、`taskSus`、锁定时间 `lt:<pkg>` |

`AppRepo.PREFS = jiajilock_apps`，`TrackerService.PREFS = jiajilock_state`（**改字段前先确认落在哪个文件**，历史上导出漏读就是因为分散在三个文件里）。

日志落盘三份：
`Android/data/.../log_day_yyyyMMdd.txt`（当天全量，实时追加）、`Download/jiaji_log_yyyyMMdd.txt`（同一份的镜像，增量追加，最多落后 60 秒）、`Android/data/.../log_now.txt`（最近 200 条滚动窗口）。跨天自动换文件并删掉旧的，只留当天。
广播结果落 `Android/data/.../files/rights/*.txt`（读需要 shell）与 `Download/jiaji_bridge/*.txt`（公共，任何人都能读）。

## 3. 线程模型（最重要）

- **主线程**：`TrackerService` 的 1 秒 Handler 轮询、UI。
  → 主线程里**绝不能**碰 MediaStore / Shizuku / `dumpsys` / 大文件读写（曾因 MediaStore 写日志导致 `TrackerService` 启动超时 ANR）。
- **独立线程**：`refreshFocusAsync()`（dumpsys 焦点，30 秒一次）、`writeLogsAsync()`（日志落盘，2 秒一次）、`LockService` 的冻结线程。
- **看门狗线程**：3 秒一次检查主线程是否卡死，卡住就 dump 堆栈到 logcat。
- **AlarmManager 心跳**：60 秒一次 `ACTION_HEARTBEAT`，用于系统冻结后把进程叫回来补一轮计时。

## 4. 前台识别的三条路（优先级从高到低）

1. `UsageStatsManager.queryEvents(now-10min, now)` —— 主力，纯本地不耗电
2. 焦点兜底：`ShizukuBridge.shellRun("dumpsys window|...dumpsys activity...")` —— **只在第 1 条返回空时用**
3. 沿用上一次 `curPkg` —— 读不到时继续计时，`failN` 计数

停表判定的防抖：连续 5 秒都读不到且沿用不上，才算「停表」。

## 5. 已知坑（踩过的，别再踩）

1. **`pm list packages --suspended` 在 Android 12 不支持**（`Error: Unknown option`）。判断冻结只能读 `dumpsys package` 里的 `suspended=true`。
2. **B 站/视频类应用会误发 `ACTIVITY_STOPPED`**，不能单帧判「退后台」，否则每几分钟就断一次计时。
3. **荣耀/华为 MagicOS 会冻结整个进程**（心跳也可能被压）。空档 >60 秒必须用 `queryEvents` 按时间戳**补算**，不能直接丢弃。
4. **`dumpsys window` 的 `mCurrentFocus` 在部分 ROM 上长期为空或滞后**（实测切到设置它仍报旧应用）。焦点只能做兜底，不能覆盖 UsageStats。
5. **服务在息屏时被重启后收不到 `SCREEN_ON`**，`screenOn` 会一直是 false（表现为 `foreground=-`）。要定期用 `PowerManager.isInteractive()` 校正。
6. **广播/HTTP 的 `lock` 回执不代表已上锁**：派发是异步的，接收器还在主线程上等待会把 `LockService.onCreate` 一起堵住。判真只能读 `r.status` 的 `locked / lockLeftSec`。
7. **`pm suspend` 成功时通常没有输出**，失败才有 `Error/Exception`。判定成功要看「不含错误关键字」，不要要求非空。
8. **任务模式（强制使用）冻结的集合必须和「超额冻结」分开**：任务结束只解自己冻的，已超额冻结的必须跳过，否则会顺带解开别人的锁。
9. **跨天重置要清 `limlock:`**（额度锁），只清 today/suspended 是不够的。
10. **`dumpsys` 每次都是 fork 一个进程**，频率高了会把 Shizuku 服务端打到 OOM（实测崩溃），所以节流到 30 秒。
11. 日志落三份，不是一个文件：
    - `log_now.txt`：最近 200 条环形窗口，UI 与 `r.log` 都读它（SharedPreferences 里的同一份快照），写入是异步的；
    - `log_day_yyyyMMdd.txt`：当天全量，**同步追加**，一行一次 `append`，进程重启不丢；
    - `Download/jiaji_log_yyyyMMdd.txt`：上面那份的镜像，最长 60 秒补一次，**只追加增量**（按 `pubLen` 偏移），File API 优先、MediaStore 兜底。
    跨天自动换文件并删掉旧的，只留当天。排查历史事件看 `Download` 那份；看"刚刚发生了什么"看 `log_now`。
12. **桌面（Launcher）计入使用时长**：`readForeground` 只排除输入法和 SystemUI，
    桌面和普通应用一样会开始计时。这是 2026-11-14 定的语义（与"事件补记"那条路径一致），
    不要再当成缺陷。
    route 里桌面会刷出很多几秒的碎片，所以 `addRoute` 对"相邻同包"做了合并
    （秒数累加、保留最早开始时间），避免 400 段上限被挤满。

14. **冻结 / 解冻的回执必须等真实结果**：`AppRepo.pmSync(suspend, pkg, timeout)` 返回
    `ok / pending / failed`，通道回 `freeze=on` / `freeze=on-pending` / `freeze=failed <首行>`。
    不要再写“先回成功、结果在回调里”——调用方会以为冻上了，实际什么都没发生。
15. **解冻失败不能清记录**：清了本地集合、系统里仍 `suspended=true`，就是“僵尸冻结”
    （界面说没冻、应用打不开、也没人重试）。失败要入 `unfreeze_pending`，
    `ShizukuBridge.onBinderReady` 或服务启动时消费。
16. **`scanSuspended()` 是全系统的**：它包含别的工具冻的包。任何批量解冻都必须限定在
    `(autoSus ∪ hardSus)` 之内，并过滤白名单 / 系统应用——否则就是“开一次 App 解冻别人一堆应用”。
17. **解冻成功要连 `autoSus` 一起清**：只 remove `hardSus` 的话，下一个 tick 的 `enforceLimits`
    看到 `used >= limit` 会立刻再冻上，表现成“点了解冻几秒又冻住”。走 `clearFreezeRecords()`。
18. **`pm` 的成功输出不止一种**：`pm unsuspend` 成功会打印 `Package x new suspended state: false`
    （既不是空串也不含 success）。判据统一走 `AppRepo.pmState(out, wantSuspended)`，不要各写一份。
19. **交互式 pm 操作有独立线程池**（`PM_INTERACTIVE`）：跨天那刻批量解冻会排几十个任务，
    每个先 sleep 0~1.2s，手动解冻排在后面必定超时。
20. **开发者选项含破坏性操作**：一键清除所有数据、模拟初启动、跨天重置、测试冻结都在
    设置→开发者选项里，普通用户碰不到；写客服话术时别让人误按。
21. **已知未做**：面板通知仍是 1Hz 无条件 `startForeground`（N1）。耗电与通知栏占用可感知，
    按“功能优先”保留，别当新 bug 报。

13. `targetSdk 30`：**不触发**前台服务 type 的强制要求（那条只对 `targetSdk >= 34` 生效），也不受 Android 12+ 的"后台不许起前台服务"限制。
    但国产 ROM 仍可能因为自启动/后台管理拒绝 `startForeground`，所以 `startForeground` 一律包在 `try/catch` 里，失败不致命（服务降级继续跑）。

22. **强制使用任务的 `taskSus` 是唯一“只能靠代码清”的集合**（没有跨天清理、没有启动清扫）：
    结束任务统一走 `AppRepo.endTask(c, kind)`——清集合 + 解冻（失败入 `unfreeze_pending`）+ 清 `lt:`；
    `setTaskRunning(c, false)` 里也内置了这层收口，兜住“界面关任务 / 切 barrier”这类入口；
    `TrackerService.onCreate` 还有一道孤儿清扫（`taskSus` 非空但任务已死时解冻）。
    不要再写 `unsuspendAllAsync(s); setTaskSus(空);` 的老写法——失败就永久静默。
23. **派任务时 `done` 要合并上次残留**（`new HashSet<>(getTaskSus(c))`），不能整个覆盖：
    上一次 suspend 失败留下的包既不在新集合、旧集合也被丢，就没人再解它们了。
24. **任务目标被卸载会让任务永远挂住**：`checkTask` 每分钟查一次目标是否还装着，没了就 `finishTask`。
25. **统计页的块可以点**：环图扇区 / 图例行 / 分时柱 / 每日节点都会把明细写到顶部那条 `detailBar`；
    命中判定在各自的 `onTouchEvent` 里（拖动不算点击，用手势 `moved` 标记区分）。

▲ 开发者选项含破坏性操作（清数据 / 模拟初启动 / 跨天重置 / 测试冻结），普通用户碰不到。

26. **更新链路有三道闸**：`check` 60 秒节流（GitHub 未认证 API 只有 60 次/小时）、
    `install` 10 分钟节流、下载 30MB 上限。`tooSoon()` 用的是 `jiajilock_apps` 里的时间戳。
27. **后台拉起安装器会被 BAL 拦**：`startActivity` 失败不再回“更新失败”，改成发一条可点通知，
    回执写 `installed=pending`。看到这个状态就说明包已下载校验好、在 Download 里了。
28. **`tag` 和 `apk` 必须来自同一个 release 段**（`pickRelease`）：
    以前 tag 取全列表最大、apk 取第一个 .apk，最新 release 只挂源码时就会“新版本号 + 旧包”。
29. **写命令带 `tid` 幂等号**：插件三层兜底（广播 → 唤醒 → act）在回执丢时会重发，
    App 侧记最近 20 个 tid，重复的直接回 `dedup=1` 不执行。
    没有它 `addlimit --ei delta 30` 会被执行 2~3 次（+30 变 +90）。
30. **`task` 的 kind 只认 `charge` / `use`**：写错时以前会按 TASK_USE 派下去、taskPkg 为空，
    于是冻结全部非系统应用且任务永不完成。App 两处 + 插件 + 工具 schema 的 enum 都做了。
31. `c.update` 是默认档（`cap_update` 默认 true），可在权利许可里关掉：
    任何本机应用都能触发一次更新流程，但只会装“包名一致 + 版本更高 + 同签名”的包。

32. **强制白名单是“免疫一切”**：`FORCED`（Operit / app.operit / Shizuku / 家机锁 / 桌面）
    + 输入法 + 桌面，统一在 `isWhitelisted()`；`doFreeze` 里它排在“包是否安装”之前
    （没装也照样免疫）。`setLimitRaw` 是唯一写额度的入口，白名单在这里就被拒。
33. **`scanSuspended()` 返回的是全系统**：跨天对账、WIPE、白名单误冻清理都必须先取交集
    `sys ∩ 本机记录`，否则会解到别的工具（小黑屋/冰箱）冻的应用。

## 6. 构建

```bash
cd <项目根目录>
bash build.sh          # aapt2 → javac → d8 → 合包 → 签名
# 产物：build/jiaji-lock-<VERSION_NAME>.apk
# 版本号在 build.sh 的 VERSION_CODE / VERSION_NAME
```

签名：`ds.keystore`（DN=CN=DS）。**这是唯一能覆盖安装的签名，丢了就只能卸载重装、数据全丢。**

## 7. 自测建议（不需要点界面）

```bash
# 广播方式（Shizuku shell 身份）
am broadcast --include-stopped-packages -a com.as.jiajilock.r.status -p com.as.jiajilock
cat /sdcard/Android/data/com.as.jiajilock/files/rights/status.txt

# HTTP 方式（App 内开启本地 API 后）
curl -s http://127.0.0.1:8721/api/status
curl -sN http://127.0.0.1:8721/api/events      # SSE
```

13 个通道：读 `r.status/totals/log/left/route/rights`，写 `c.setlimit/addlimit/resetlimit/locklimit/task/lock/unlock`。
鉴权顺序：`X-Token` → `?token=` → `Cookie: jiaji_token`（Cookie 只认本机来源）。

## 8. 审查时请重点看

- `TrackerService.pollOnce()` 的时序（屏幕状态 → 前台 → 停表 → 结算 → 冻结）
- `checkDay()` / `loadTotals()` 的跨天边界（谁是今天、`since` 要不要重置）
- `LockService.release()` 是否漏清状态（`LEFT_UNTIL`、闹钟、`taskSus`）
- `PermReceiver.execCmd()` 的权限校验顺序（`cap_*` 权利许可 → `barrierBlock` → 任务开关）
- `HttpApi` 的鉴权与 CORS 边界（Cookie 只在可信 Origin 生效）
- `AppRepo.pmSync()` 的超时与三态（`ok / pending / failed`），以及 `unfreeze_pending` 的入队—消费闭环
- `TrackerService.checkDay()` / `loadTotals()` / `resetDayData()` 三条跨天入口的差异（谁碰系统、谁只碰记录）
- `StatsActivity` 的历史归档边界（`saveHistArchive` 写入时机、`hist_days` 截断、跨月标签）

## targetSdk 为什么是 30

2.7.2 从 33 降到 30，是一次有意的降级，原因是 Android 12+ 的「后台启动前台服务」限制
只对 `targetSdk >= 31` 生效。降到 30 之后，广播唤醒进程就能直接 `startForegroundService`，
不再需要靠可见组件兜底。顺带还有两个好处：`setExactAndAllowWhileIdle` 不需要
`SCHEDULE_EXACT_ALARM`；`POST_NOTIFICATIONS` 不是运行时权限（通知默认开）。

代价（都已接受）：
- **上不了 Google Play**（上架要求 targetSdk >= 35）。本项目是侧载分发，无影响。
- scoped storage 照样生效（targetSdk >= 30 就强制），Download 直写仍然依赖 ROM 放行 + MediaStore 回退。
- Android 14+ 的后台启动 Activity 限制按**系统版本**判定，不看 targetSdk，
  所以 `WakeActivity` 的兜底能力在 14+ 会变弱，降 targetSdk 救不了。
- PendingIntent 全部已用 `FLAG_IMMUTABLE`、组件全部显式 `exported`，不受影响。
