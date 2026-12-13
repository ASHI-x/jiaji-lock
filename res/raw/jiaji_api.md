# 家机锁 · 广播接口完全手册

> 版本：2.7.0+1（versionCode 4）
> 包名：`com.as.jiajilock`
> 适用场景：把「家机锁」当成一个可被外部程序驱动的**设备管控服务**：
> 机（对方/你的另一个 App/脚本）通过广播**读状态**、**下命令**；
> 家机锁通过广播**发通知**、**回传口令**、**报成就**。
>
> 🙋 看不懂？**把这份文档直接丢给你的 AI（小机）**，让它照着帮你写代码 / 发命令。

---

## 0. 一分钟上手

```bash
# 读一次基础状态（默认档，本来就开着）
am broadcast -a com.as.jiajilock.r.status -p com.as.jiajilock

# 看结果（文件三选一）
cat /sdcard/Android/data/com.as.jiajilock/files/rights/status.txt
logcat -d | grep jiaji-rights
# 或者监听回播：com.as.jiajilock.r.result

# 给某个应用设 60 分钟额度（默认档）
am broadcast -a com.as.jiajilock.c.setlimit -p com.as.jiajilock \
  --es pkg com.example.chat --ei min 60

# 全屏锁定 10 分钟，带口令
am broadcast -a com.as.jiajilock.c.lock -p com.as.jiajilock \
  --ei min 10 --es pass 我错了 --es msg 该写作业了
```

> `-p com.as.jiajilock` = `setPackage()`，**一定要带**。Android 8+ 起，
> 静态注册的接收方只收得到"显式广播"（指定了包名的），不带包名会被系统丢掉。

---

## 1. 总览

### 1.1 两个方向

| 方向 | action 前缀 | 谁发起 | 用途 |
|---|---|---|---|
| 外部 → 家机锁 | `com.as.jiajilock.r.*`（读）<br>`com.as.jiajilock.c.*`（控制） | 外部 App / 脚本 / shell | 读状态、设额度、锁定、派任务 |
| 家机锁 → 外部 | `com.as.jiajilock.PASSCODE`<br>`com.as.jiajilock.NOTICE`<br>`com.as.jiajilock.ACHIEVEMENT`<br>或自定义 action | 家机锁 | 口令回传、超额通知、成就通知 |

### 1.2 权利许可（逐条开关）

家机锁的每一个通道都可以单独开关，位置：**规则 → 权利许可**。

- **默认档（常开）**：不用授权就能用
- 其它通道：需要手动打开对应开关
- 没授权的通道一律返回 `DENIED：通道「xxx」未授权（规则 → 权利许可）`

| 档位 | 读取通道 | 控制通道 |
|---|---|---|
| 默认（常开） | `status`、`rights` | `setlimit`、`lock`、`unlock` |
| 需授权 | `totals`(cap_total)、`log`(cap_log)、`left`(cap_left)、`route`(cap_route) | `addlimit`(cap_addlimit)、`resetlimit`(cap_resetlimit)、`locklimit`(cap_locklimit)、`task`(cap_task)、`freeze`(cap_freeze) |

### 1.3 结果放在哪

每个请求的结果会同时写到多个地方，按可靠性排序：

| # | 位置 | 谁可读 | 说明 |
|---|---|---|---|
| 1 | `/sdcard/Android/data/com.as.jiajilock/files/rights/<名字>.txt` | 仅 shell（Android 11+） | 主路径，本地文件、毫秒级可见 |
| 2 | `/sdcard/Download/jiaji_bridge/<名字>.txt` | **任何人** | 公共回执桥。部分 ROM 把 `Android/data` 锁得连 shell 都读不到，只有这一份能读；App 异步写，比 1 慢几十~几百毫秒 |
| 3 | logcat `tag = jiaji-rights` | shell / Logcat App | 调试用 |
| 4 | 回播广播 `com.as.jiajilock.r.result` | 配了「入口」的外部 App | extras = `name` / `granted` / `text` |

> **并发读**：请求时加 `--es tag 唯一后缀`，1 和 2 都会另写一份 `<名字>_<后缀>.txt`。
> 读的时候**两个位置都轮询**（谁先出现读谁），才能同时兼顾速度与被锁 `Android/data` 的机型。
> 桥目录里 2 分钟前的残留由 App 自动清理。

### 1.4 运行模式对通道的影响

`控制台 → 模式`：

- **仅屏障模式（barrier）**：只做锁定类功能。下面这些通道**一律返回 DENIED**：
  `totals`、`log`、`left`、`route`、`setlimit`、`addlimit`、`resetlimit`、`locklimit`、`task`、`freeze`
- **监控模式（monitoring）**：全部通道可用

---

## 2. 外部 → 家机锁：读取通道

命令格式（统一）：

```bash
am broadcast -a com.as.jiajilock.r.<名字> -p com.as.jiajilock [--es tag 后缀]
```

| 名字 | 权限档 | 作用 | 结果文件 |
|---|---|---|---|
| `status` | 默认 | 基础状态（监控/前台/停留/今日/模式/任务/面板/锁定/停表明细/诊断） | `rights/status.txt` |
| `rights` | 默认 | 当前许可一览（每条通道 开/关） | `rights/rights.txt` |
| `totals` | cap_total | 今天各应用已用时长（秒），按降序 | `rights/totals.txt` |
| `log` | cap_log | 操作日志（最新在前）。`--ei n 50` 控制条数，1~200，默认 50 | `rights/log.txt` |
| `left` | cap_left | 每个"设了额度"的应用：已用 / 上限 / 剩余（秒） | `rights/left.txt` |
| `route` | cap_route | 今天的停留时间线：每段 `开始时间 / 应用 / 停留 / 包名`，`sum` 为该时段合计（时段聚合，不采集定位）。`--ei n` 段数（1~400，默认 50），`--ei h` 只看最近 N 小时（0=全天） | `rights/route.txt` |

### 2.1 `status` 返回字段（全）

```
time=2026-10-16 22:03:20            # 本次查询时间
# 时间单位：秒（min/delta 参数单位：分钟）
monitor=running|stopped             # 监视在不在跑
foreground=某游戏                    # 当前前台应用名
dwellSec=451                        # 本次停留（秒）
todaySec=466                        # 今天累计（秒，当前前台那个应用）
logCount=200                        # 日志条数（滚动窗口）
mode=monitoring|barrier|""          # 运行模式
task=charge|use|none                # 当前任务类型
panelOn=true|false                  # 通知页「监控面板」开关
panelHidden=true|false              # 面板此刻是否被收起
locked=true|false                   # 是否正在全屏锁定
lockLeftSec=0                       # 锁定剩余秒数
lockInfo=10min +pass                # 锁定信息
stop_sec_screen=110                 # 今天因"息屏"停表的秒数
stop_sec_notouch=30558              # 今天因"无操作"停表的秒数
stop_sec_nofg=2                     # 今天因"读不到前台"停表的秒数
stop_sec_gap=0                      # 今天因"服务被冻的空档"停表的秒数
noTouchSec=300                      # 无操作停表阈值（秒）
fgIsGame=true|false                 # 当前前台是否被识别为游戏/沉浸类
fgPkg=com.example.game        # 前台包名
fgOrient=6                          # 前台主界面的 screenOrientation（-1=读不到）
dwellMaxToday=210                   # 今天最长的一次"本次停留"（秒）
dwellMaxWho=某游戏                   # 那次是哪个应用
switchCntToday=11                   # 今天发生了几次"真切换"
dbg=最后一条事件是它退后台(com.xx)   # 读前台出问题时的现场说明（正常为空）
romScreen=yes|no|?                  # 这台 ROM 是否记录亮灭屏事件（?=还没探到）
shCalls=123 shFail=0 shLastMs=169 shPerMin=2   # Shizuku 调用计数（诊断用）
```

> `foreground` 现在是**真实前台**，包括桌面（如 `华为桌面`）和家机锁自己：
> 显示家机锁时会同时停表（计入 `stop_sec_*` 里的对应项），不会再顶着上一个应用不放。

---

## 3. 外部 → 家机锁：控制通道

命令格式：

```bash
am broadcast -a com.as.jiajilock.c.<名字> -p com.as.jiajilock [参数...]
```

### 3.1 一张总表

| 名字 | 权限档 | 参数 | 作用 |
|---|---|---|---|
| `setlimit` | 默认 | `--es pkg xx --ei min 60` | 设置某应用今日额度（分钟）。`min 0` = 取消额度 |
| `addlimit` | cap_addlimit | `--es pkg xx --ei delta -30` | 加减额度（分钟，正=加，负=减，单次最多 ±1440） |
| `resetlimit` | cap_resetlimit | `[--es pkg xx]` | 重置"今天已用时长"（不给 pkg = 全部）。**不动上限** |
| `locklimit` | cap_locklimit | `--es pkg xx --ez on true` | 锁定额度：锁了以后在 App 里也改不动，次日自动解锁 |
| `freeze` | cap_freeze | `--es pkg xx [--ez on false]` | 直接冻结 / 解冻应用（24 点自动解除；白名单与系统应用一律拒绝） |
| `task` | cap_task | `--es kind charge\|use [--es pkg xx] [--ei min 30] [--ei floor 10]` | 派任务锁定 |
| `lock` | 默认 | `[--ei min 10] [--es pass 口令] [--es msg 留言]` | 全屏锁定（1~240 分钟，默认 10） |
| `unlock` | 默认 | — | 立刻解除全屏锁定 |

### 3.2 逐条详解

#### `setlimit` — 设置额度

```bash
am broadcast -a com.as.jiajilock.c.setlimit -p com.as.jiajilock \
  --es pkg com.example.app --ei min 30
```
- `min` 范围 **0~1440**（分钟），0 = 取消额度
- 返回里若出现 `auto=已解冻（新上限 30min > 今日已用）`：
  说明该应用原本因为超限被冻结，**新上限高于今天已用**，所以自动放行
-  ​行为：额度用完 →（默认）**冻结该应用**；可在「规则 → 应用额度 → 真冻结」关掉，改成只提醒
- 白名单应用 / 系统进程不参与额度：被拒时回执会写 `effective=false`，
  `limit=` 后面跟的是**实际生效值**（不是请求值）

#### `addlimit` — 加减额度

```bash
am broadcast -a com.as.jiajilock.c.addlimit -p com.as.jiajilock \
  --es pkg com.example.chat --ei delta -30
```
- `delta` 正数=加、负数=减，单次上限 ±1440
- 结果行：`pkg=... 60 -> 30 unit=minute`

#### `resetlimit` — 重置已用

```bash
am broadcast -a com.as.jiajilock.c.resetlimit -p com.as.jiajilock --es pkg com.example.app
am broadcast -a com.as.jiajilock.c.resetlimit -p com.as.jiajilock          # 全部
```
- 只清"已用时长/提醒记忆"，**不动上限**
- 顺带把该系统里冻着的它解冻（不然会出现"记录清了但还冻着"）

#### `locklimit` — 锁定额度

```bash
am broadcast -a com.as.jiajilock.c.locklimit -p com.as.jiajilock \
  --es pkg com.example.app --ez on true
```
- `on true` 锁 / `false` 解锁；`--ez on` 省略时默认 true
- 语义：**锁了之后 App 里改不动**（输入框变灰、删除键隐藏）；跨天自动解锁

#### `freeze` — 直接冻结 / 解冻应用

```bash
# 冻结（默认 on=true）
am broadcast -a com.as.jiajilock.c.freeze -p com.as.jiajilock --es pkg com.example.game

# 解冻
am broadcast -a com.as.jiajilock.c.freeze -p com.as.jiajilock \
  --es pkg com.example.game --ez on false
```

- 权限档：`cap_freeze`（**默认关闭**，规则 → 权利许可里手动打开）
- `on` 省略时默认 `true`（冻结）
- **24 点自动解除**：冻结记录和跨天重置绑在一起，零点会自动解冻
  （手动冻结与"超额自动冻结"分开记账，互不影响）
- **白名单应用一律拒绝**：包括 Operit、Shizuku、家机锁自己、桌面，以及你自己加进白名单的应用
- **系统应用一律拒绝**：预装应用（计算器、设置、SystemUI 等）不允许冻结，
  否则 suspend 掉 SystemUI / 电话会让设备处于半不可用状态
- 解冻不受这两条限制，但白名单 / 系统应用本来也不会被冻，所以实际也用不上
- 结果行：`pkg=... freeze=on note=24 点自动解除` / `pkg=... freeze=off`

#### `task` — 派任务

```bash
# 充电任务：插电 或 低于 10% 放行
am broadcast -a com.as.jiajilock.c.task -p com.as.jiajilock \
  --es kind charge --ei floor 10

# 强制使用任务：这段时间只能用「xx」，其他应用冻结，用够 30 分钟自动放行
am broadcast -a com.as.jiajilock.c.task -p com.as.jiajilock \
  --es kind use --es pkg com.example.game --ei min 30
```
- `kind` 只能 `charge` / `use`；`use` 必须带 `--es pkg`
- `min` 默认 30；`floor`（低电兜底）默认 10

#### `lock` — 全屏锁定

```bash
am broadcast -a com.as.jiajilock.c.lock -p com.as.jiajilock \
  --ei min 10 --es pass 我错了 --es msg 该写作业了
```
- `min` 1~240（默认 10）
- `pass` 口令：对方输入正确口令可提前解锁；**口令会按设置回传给机**（见第 4 节）
- `msg` 留言：显示在锁定界面上
- **等级 = Moderate 时不带 `pass` 会被拒绝**（这是等级语义，不是 bug）

#### `unlock` — 解除锁定

```bash
am broadcast -a com.as.jiajilock.c.unlock -p com.as.jiajilock
```

### 3.3 返回示例

```
OK
cmd=setlimit
pkg=com.example.app	limit=30	unit=minute
```
失败：
```
DENIED：通道「addlimit」未授权（规则 → 权利许可）
ERR：缺 --es pkg
DENIED：当前是「仅屏障模式」，通道「task」不可用（额度/监控属于 monitoring）
```

---

## 3.9 静默唤醒（给插件 / 脚本用）

有些 ROM 会拦掉「静态广播接收器的后台唤醒」，这时发广播进去是没人接的。
可以先把它拉起来，而且**不会跳到主界面**：

```bash
am start -n com.as.jiajilock/.WakeActivity
```

- 透明、无界面的空页面，**不可触摸**，1.5 秒后自己关闭
- 作用：把进程叫起来，让紧接着的广播有人处理
- 这 1.5 秒内它是「可见组件」，顺带绕过安卓 12+ 的「后台不许起前台服务」限制
- `singleTask`：重复调用不会叠页面，只会重新计时
- 老版本 App 没有这个页面时 `am start` 会失败，可退回拉主界面（会有跳转）
- **Android 14 / 15 上这条兜底可能失效**：后台启动 Activity（BAL）限制按系统版本收紧，
  不再看 targetSdk。10~13 上靠 `SYSTEM_ALERT_WINDOW` 豁免还能起来，14+ 更容易被拒。
  到那时只能靠用户在系统里放行自启动 / 后台运行。

典型用法（插件侧逻辑）：

```bash
am broadcast ... -a com.as.jiajilock.c.lock -p com.as.jiajilock   # 先直接发
# 没拿到回执 -> 看进程在不在
pidof com.as.jiajilock || am start -n com.as.jiajilock/.WakeActivity
sleep 2
am broadcast ... -a com.as.jiajilock.c.lock -p com.as.jiajilock   # 再发一次
```

### 3.9.1 推荐的调用姿势（插件已在用）

```bash
BR=/sdcard/Download/jiaji_bridge
D=/sdcard/Android/data/com.as.jiajilock/files/rights
TAG=t$RANDOM
rm -f $BR/status_$TAG.txt $D/status_$TAG.txt 2>/dev/null
# 显式广播：-n 指定组件，不依赖 manifest 里的 intent-filter 登记
# -p 保留（带包名的广播不受 Android 8+ 后台隐式广播限制）
# --include-stopped-packages：被 force-stop 过的进程也投递得到
am broadcast --include-stopped-packages \
  -n com.as.jiajilock/.PermReceiver \
  -a com.as.jiajilock.r.status -p com.as.jiajilock --es tag $TAG
# 轮询两处，谁先出现读谁（最多 10 秒）
i=0; while [ $i -lt 50 ]; do
  [ -f $BR/status_$TAG.txt ] && { cat $BR/status_$TAG.txt; break; }
  [ -f $D/status_$TAG.txt ] && { cat $D/status_$TAG.txt; break; }
  sleep 0.2; i=$((i+1))
done
```

要点：
- **显式、隐式都能用**。manifest 里 `<intent-filter>` 的 action 名单仍然保留（隐式调用不会失效），但显式广播不受那份名单约束 —— 以后新加 action 忘了登记也不会「发出去没人接」。
- **必须带 `--include-stopped-packages`**，否则 force-stop 过的应用收不到（显式隐式都一样）。
- 进程没被唤醒时（部分 ROM 拦静态接收器），先 `am start -n com.as.jiajilock/.WakeActivity` 再重发一次。

## 4. 家机锁 → 外部：发送通道

### 4.1 先配"入口"

位置：**通知页 → 广播 → ○ 入口**

| 入口 | 发去哪个 action | 需要填 |
|---|---|---|
| **关闭** | 什么都不发 | — |
| **Operit** | `com.ai.assistance.operit.EXTERNAL_CHAT`（并 setPackage 到 Operit） | **chatID**（不填 → 一律拦截，防止误落到当前对话） |
| **其它** | 三个默认 action（见下）；或你自定义的 action | **目标包名**（必填，用于显式广播）；**自定义 action**（可留空） |

### 4.2 三种消息 + 格式

| 触发时机 | 默认 action（入口=其它、且没填自定义时） | extras | message 格式 |
|---|---|---|---|
| 口令回传 | `com.as.jiajilock.PASSCODE` | `chat_id`, `message`, `type=passcode` | `[passcode to you]{口令}` |
| 超额冻结 | `com.as.jiajilock.NOTICE` | `chat_id`, `message`, `type=notice` | `[notices]{应用名}因超额于{时间}被冻结` |
| 达到百分比 | `com.as.jiajilock.NOTICE` | 同上 | `[notices]{应用名}于{时间}已达到额度{百分比}，剩余额度{百分比}` |
| 达成成就 | `com.as.jiajilock.ACHIEVEMENT` | `chat_id`, `message`, `type=achievement` | `[ACHIEVEMENT]{成就名}{星级}已达成！{达成条件}` |

- **自定义 action**：在"目标包名"下面那个框里填。填了之后**所有消息都发到它**，用 `type` 区分（`passcode` / `notice` / `achievement`）。
- **闸门规则**（`bcBlockReason`）：入口=关闭 → 不发；入口=Operit 但 chatID 为空 → 不发。
- 每个消息还有各自的开关（通知页）：`○ 口令回传`、`○ 超额`、`○ 百分比阈值`、`○ 成就通知`。

---

## 5. 本地 HTTP API（给网页端 / 脚本）

浏览器有安全沙箱，**拿不到 Android 广播**。所以另开了一个本地 HTTP 口，
端点和广播 **1:1 对应**，权限档（权利许可）、仅屏障模式限制也完全一样。

**开启**：通知页 → -广播 → 本地 HTTP API（默认关闭）

| 项目 | 值 |
|---|---|
| 地址 | `http://127.0.0.1:8721`（端口被占会自动 +1，以 App 上显示的为准） |
| 鉴权 | 默认**免 Token，什么都不用带**；开了「要求 Token」或「允许局域网访问」才校验 |
| 监听范围 | 默认**只监听 127.0.0.1**；「允许局域网访问」才监听 0.0.0.0（此时强制校验 Token） |
| CORS | 已开（`Access-Control-Allow-Origin: *`），OPTIONS 预检直接 204 |

**Token 三档**（都在同一块页面上，改完立刻生效）：

| 档位 | 请求要不要带 Token | 适合 |
|---|---|---|
| **免 Token**（默认） | 不用带 | 手机上的网页 / 脚本，图省事 |
| 要求 Token + 随机 32 位 | 带 `X-Token: <32位>` 或 `?token=<32位>` | 想防同机其它 App 乱调 |
| 要求 Token + 自定义 | 带 `X-Token: <你填的>`，例如 `mypage` | 手打方便；「重置 Token」会连自定义一起清掉 |
| ⚠️ 自定义 Token + 局域网 | — | 开了「允许局域网访问」后，自定义 Token **至少 8 位**，否则保存会被拒绝（已存着的短口令会被自动改回随机 32 位） |

> Token **只需配一次**，长期有效（除非你点「重置 Token」），不是每次请求都由机来问。
> 调用方把它存进自己的配置里就行。

### 登录一次，之后不用再带 Token（Cookie）

不想每次写请求头，就让浏览器**记一次**：

```bash
# 1) 登录：把 <Token> 换成页面上显示的那个
curl -i "http://127.0.0.1:8721/api/login?token=<Token>"
#    返回里会有：Set-Cookie: jiaji_token=<Token>; Path=/; Max-Age=2592000; SameSite=Lax

# 2) 之后同源/同站请求，浏览器自己带 Cookie，你不用写任何头
curl "http://127.0.0.1:8721/api/status"
```

- App 页面上也有 **「复制登录链接」** 按钮：浏览器打开一次就行 ——
  **会先写好 Cookie，然后自动跳到面板页**（curl / 脚本访问同一地址仍返回 JSON）。
- Cookie 有效期 **30 天**，`Path=/`，`SameSite=Lax`。
- 判定顺序：`X-Token` → `?token=` → `Cookie: jiaji_token=...`，三者任一正确即可。
- 跨源页面要用 `credentials: 'include'`（服务端已回显 `Access-Control-Allow-Origin`
  并带 `Access-Control-Allow-Credentials: true`）：

```javascript
await fetch('http://127.0.0.1:8721/api/login?token=' + T);   // 一次
const r = await fetch('http://127.0.0.1:8721/api/status',
                      {credentials: 'include'});             // 之后不用带头
```

### 事件推送（SSE，`/api/events`）

口令回传、超额冻结、百分比提醒、成就达成，是「家机锁主动告诉你」的东西。
广播能告诉机，网页端就用这条流：

```javascript
const es = new EventSource('http://127.0.0.1:8721/api/events?token=你的Token');
es.onmessage = (e) => {
  const m = JSON.parse(e.data);
  console.log(m.time, m.type, m.text);
  //  m.type: passcode | notice | pct | achievement
  //  m.text: 就是原本走广播的那段文本
};
```

```bash
# 命令行看（-N 不缓冲）
curl -N "http://127.0.0.1:8721/api/events?token=你的Token"
#   : connected
#   data: {"type":"notice","text":"[notices]某应用因超额于21:30被冻结","time":"21:30:12"}
```

| 项目 | 说明 |
|---|---|
| 鉴权 | `?token=` 或 Cookie（**浏览器 EventSource 不能带自定义头**，别用 X-Token） |
| 心跳 | 每 20 秒一行 `: ping`（注释帧，浏览器忽略） |
| 连接上限 | 同时最多 8 条，超了 503 |
| 断线 | 浏览器自动重连；**不补发断线期间的事件** |
| 推送条件 | 事件发生就推，**不受「入口」设置影响**（入口只影响广播）；各功能开关照旧生效 |
| 与广播并存 | 不冲突，两边都发 |

| type | 什么时候推 | 受哪个开关控制 |
|---|---|---|
| `passcode` | 口令解锁成功回传 | 通知页 → 口令回传 |
| `notice` | 应用超额被冻结 | 通知页 → 超额 |
| `pct` | 达到额度百分比阈值 | 通知页 → 百分比阈值 |
| `achievement` | 达成成就 | 通知页 → 成就通知 |

> SSE 是**单向**（服务端→你）。发命令还是用普通 POST 端点。

### 内置网页面板

App 自带一个网页版面板（暗色，和 App 一个风格），不需要装任何东西：

```
http://127.0.0.1:8721/          ← 或 /ui
局域网：http://<手机IP>:8721/
```

- 显示：模式 / 前台应用 / 本次停留 / 今日总计 / 额度进度条（≤50% 绿、≤85% 黄、其余红）/ 事件流
- 能操作：全屏锁定 10 分钟、解除锁定
- 事件流就是 `/api/events`，口令回传、超额、百分比、成就都会实时滚进来
- 需要 Token 时：页面右上角「Token」按钮填一次（存 localStorage，下次自动用），
  也可以直接带参数打开 `/?token=xxx`
- 面板本身是静态页（不含数据），所以不带 Token 也能打开；**数据请求才鉴权**

> 端口以 App 里显示的为准（被占会自动 +1）。

**安全边界（重要）**：

Cookie 是「浏览器自动带」的，所以等于**把授权交给了浏览器**。为此加了两道闸：

| 请求来源 | 带 Cookie 能不能调 |
|---|---|
| `http://127.0.0.1:*` / `http://localhost:*` | ✅ 可以 |
| 没有任何 Origin（curl、老客户端） | ✅ 可以 |
| 其它站点（`https://evil.example`、`http://192.168.x.x` 的页面） | ❌ 403（`cookie 仅限 127.0.0.1 / localhost 来源`） |
| 浏览器判定为 `Sec-Fetch-Site: cross-site` | ❌ 403 |

另外：对非本机来源，服务端只回 `Access-Control-Allow-Origin: *`、**不再回
`Allow-Credentials`**，所以那些页面即使发请求，浏览器也不让它们读到响应。
真要从别的机器/页面调，请用 `X-Token` 头。

> 限制：`SameSite=Lax` 只对「同站」请求自动发送。页面如果是从
> `http://127.0.0.1:其它端口` 打开，算同站 → 没问题；
> 页面如果是 `file://` 或 `http://192.168.x.x` 打开 → 属于跨站，Cookie 不会带，
> 这时用 **X-Token 头** 或干脆用「免 Token」档。

**端点**：

| 方法 | 路径 | 对应广播 |
|---|---|---|
| GET | `/api/status` | `r.status` |
| GET | `/api/rights` | `r.rights` |
| GET | `/api/totals` | `r.totals`（需 cap_total） |
| GET | `/api/log` | `r.log`（需 cap_log） |
| GET | `/api/left` | `r.left`（需 cap_left） |
| GET | `/api/route` | `r.route`（需 cap_route） |
| POST | `/api/setlimit` | `c.setlimit` |
| POST | `/api/addlimit` | `c.addlimit`（需 cap_addlimit） |
| POST | `/api/resetlimit` | `c.resetlimit`（需 cap_resetlimit） |
| POST | `/api/locklimit` | `c.locklimit`（需 cap_locklimit） |
| POST | `/api/freeze` | `c.freeze`（需 cap_freeze；白名单与系统应用一律拒绝，24 点自动解除） |
| POST | `/api/task` | `c.task`（需 cap_task，且任务模式要开） |
| POST | `/api/lock` | `c.lock` |
| POST | `/api/unlock` | `c.unlock` |
| GET | `/api/ping` | 探活，返回版本和端口 |
| GET | `/api/events` | **事件流（SSE）**：口令回传 / 超额 / 百分比 / 成就，实时推 |

**返回**：读 = `{"ok":true,"text":"<原始文本>"}`；控制 = 同样结构，`text` 是通道的返回文本。
控制通道**必须 POST**（用 GET 会 405）。参数可以放 query、表单或 JSON body。

**示例（免 Token 档，最省事）**：

```bash
curl http://127.0.0.1:8721/api/status
curl -X POST "http://127.0.0.1:8721/api/setlimit?pkg=com.example.app&min=60"
curl -X POST http://127.0.0.1:8721/api/lock -d '{"min":10,"pass":"我错了","msg":"该写作业了"}'
```

**示例（要求 Token 档）**：

```bash
curl -H "X-Token: mypage" http://127.0.0.1:8721/api/status
curl -X POST -H "X-Token: mypage" "http://127.0.0.1:8721/api/setlimit?pkg=com.example.app&min=60"
```

```javascript
// 网页里（本机明文 http，浏览器允许）
const r = await fetch('http://127.0.0.1:8721/api/status');      // 免 Token 档
const j = await r.json();
console.log(j.text);

// 要求 Token 档就加个头
const r2 = await fetch('http://127.0.0.1:8721/api/status',
                       {headers: {'X-Token': 'mypage'}});
```

**错误码**：`401` token 不对 / `403` 开了校验但还没生成 token / `404` 端点不存在 /
`405` 控制通道用了 GET / `504` 超时（几乎不会）。

> 实现说明：HTTP 层**直接调用**和广播同一套业务逻辑（不经过广播），
> 所以后台时也不会因为主线程调度而超时。

---

## 6. 怎么在自己的 App 里"建广播接收口"

### 5.1 动态注册（推荐）

```java
BroadcastReceiver rx = new BroadcastReceiver() {
    @Override public void onReceive(Context c, Intent i) {
        String action = i.getAction();
        String type = i.getStringExtra("type");     // passcode / notice / achievement
        String msg  = i.getStringExtra("message");  // 正文
        String cid  = i.getStringExtra("chat_id");
        Log.i("JIAJI", "收到 " + action + " type=" + type + " msg=" + msg);
    }
};

IntentFilter f = new IntentFilter();
// 方案 A：只填了一个自定义 action（在通知页填 com.example.myapp.JIAJI）
f.addAction("com.example.myapp.JIAJI");
// 方案 B：用默认的三个
f.addAction("com.as.jiajilock.PASSCODE");
f.addAction("com.as.jiajilock.NOTICE");
f.addAction("com.as.jiajilock.ACHIEVEMENT");
// 另外可以顺便收"结果回播"
f.addAction("com.as.jiajilock.r.result");

registerReceiver(rx, f);
```
> **动态注册最稳**：不受 Android 8+ "隐式广播限制"影响，App 在前台/后台都能收。
> 别忘了在合适的地方 `unregisterReceiver(rx)`。

### 5.2 静态注册（不推荐，但有坑要避开）

```xml
<receiver android:name=".MyReceiver" android:exported="true">
    <intent-filter>
        <action android:name="com.example.myapp.JIAJI" />
    </intent-filter>
</receiver>
```
坑：
1. Android 8+ 起，**隐式广播不再投递给静态注册的接收方** —— 必须让发送方 `setPackage(你的包名)`。家机锁在"入口=其它"时会自动用你填的**目标包名**做 `setPackage`，所以只要填对就能收到。
2. Android 12+ 要求组件显式声明 `android:exported`。
3. 静态注册的接收方在 App 被"强行停止"后收不到广播（除非发送方用 `--include-stopped-packages`）。

### 5.3 从你的 App 给家机锁发命令

```java
Intent i = new Intent("com.as.jiajilock.c.setlimit");
i.setPackage("com.as.jiajilock");     // ★ 必须
i.putExtra("pkg", "com.example.chat");
i.putExtra("min", 30);
sendBroadcast(i);
```
> 家机锁的 `PermReceiver` 是 `android:exported="true"`，任何 App 都能发（不需要 root/Shizuku）。
> 用脚本发（`am broadcast`）则需要 shell / root / Shizuku 身份。

---

## 7. 日志与文件位置（排错必备）

| 文件 | 内容 | 谁能读 |
|---|---|---|
| `/sdcard/Download/jiaji_log_<yyyyMMdd>.txt` | **当天全量日志**（跨天换新文件并删掉旧的） | **任何人**（文件管理器 / 无需 Shizuku） |
| `/sdcard/Android/data/com.as.jiajilock/files/log_day_<yyyyMMdd>.txt` | 同上，主写入点（实时追加） | 仅 shell（Android 11+ 限制） |
| `/sdcard/Android/data/com.as.jiajilock/files/log_now.txt` | 最近 200 条（滚动窗口，实时） | 仅 shell |
| `/sdcard/Android/data/com.as.jiajilock/files/rights/*.txt` | 各通道的最近一次返回 | 仅 shell |
| `/sdcard/Download/jiaji_bridge/*.txt` | 同上，公共回执桥 | **任何人** |
| logcat `tag=jiaji-rights` | 通道调用日志 | shell / Logcat App |

> Android 11+ 起 `Android/data` 对普通进程不可读，所以**排错一律看 `/sdcard/Download/jiaji_log_今天日期.txt`**。
>
> 三份的关系：
> - `log_day` 是**当天全量**（一行一行追加，进程重启也不会丢）
> - `Download` 那份是它的镜像，**最多落后 60 秒**（不是 60 条）
> - `log_now.txt` 和界面上的日志页仍是**最近 200 条滚动窗口**，跨天不清空
>
> 换天时旧文件自动删除，只留当天那一份 —— 不再攒 7 份快照。

日志里的关键行：
```
监视服务启动                  ← 服务重启了（进程被杀 / 手动重启）
开始计时：某游戏               ← 这一段开始计时
停表：读不到前台（failN=0 since=812s｜最后一条事件是它退后台(com.xx)）
切换：某游戏（停留 812s）→ 某社交应用  ← 谁把"本次停留"重置了、重置时已停留多久
超限冻结 com.example.app（5分钟）
已解冻：xxx
被解开：xxx（马上重新冻回去 / 已按设置重置今日已用）
```

---

## 8. 常见坑 FAQ

1. **发了命令没反应？** 先确认带了 `-p com.as.jiajilock`（`setPackage`）。
2. **返回 DENIED：通道未授权** → 规则 → 权利许可，把对应开关打开。
3. **返回 DENIED：当前是「仅屏障模式」** → 控制台 → 模式，切到监控模式。
4. **口令回传不发** → 通知页把「入口」从关闭改成 Operit/其它；Operit 入口还要填 chatID。
5. **App 被杀了还能收命令吗？** 不能。家机锁有守护进程 + Job 兜底，但被"强行停止"后需要 `--include-stopped-packages` 才投递得到广播。
6. **`lock` 没锁上** → 等级=Moderate 时必须带口令；另外悬浮窗权限、电池白名单要开。
7. **冻结失败** → 需要 Shizuku（`pm suspend` 权限）；面板会提示"冻结失败，检查 Shizuku"。
8. **`addlimit` 一次最多 ±1440** 分钟（防呆），超过会被截断。
9. **`left` 里的"剩余=0"** 表示今天额度已用尽（不一定已被冻结，取决于「真冻结」开关）。
10. **读通道并发取数据** → 文件会互相覆盖，用 `--es tag 你的唯一后缀`。
11. **`route` 不是 GPS 轨迹**：本机不采集定位。它返回的是**按时段聚合的停留表**（几点开始、停在哪个应用、停多久、合计），适合做统计；要看“发生过什么事件”用 `log`，那个是流水。
12. **成就彩蛋**：达成时会解锁并（若开了「成就通知」）广播 `[ACHIEVEMENT]...`；开发者选项里有"一键完成/清空成就"。
13. **改额度之后原来冻着的应用**：只有"新上限 > 今天已用"时才会自动解冻，其它情况保持冻结。
14. **"额度已锁"的应用**：改不了上限（要等跨天或由机来改）；若「真冻结」关掉，**锁过的应用依然会冻结**。
15. **广播长度限制**：`log`/`route` 通道内容较大时，回播广播可能被系统截断（约 100KB 级限制），**长内容请读文件**。
16. **权限前提**：悬浮窗（锁定遮罩）、通知（面板/提醒）、使用情况访问（计时）、Shizuku（冻结/解冻/焦点校正）、电池白名单（保活）。
17. **时间单位**：所有"秒"是秒，所有 `min`/`delta` 参数是**分钟**。
18. **某台机器上永远拿不到回执** → 多半是 ROM 把 `Android/data` 锁了（连 shell 都进不去）。改读 `Download/jiaji_bridge/` 即可，App 两份都会写。
19. **`status` 里的 `shCalls` / `shPerMin`** 是本进程启动以来的 Shizuku 调用计数。正常监控约 1~3 次/分钟；长期两位数说明有别的模块在反复读系统状态。
20. **息屏时段 `shPerMin` 更低是正常的**：息屏不计时，前台应用查询被拉长到 5 分钟一次。

## 9. 变更记录

| 版本 | 变更 |
|---|---|
| 2.7.0+1 | 读取通道加 `stop_sec_*` / `fgIsGame` / `dwellMaxToday` 等诊断字段；控制通道行为微调（调高额度自动解冻、只提醒模式）；成就广播 `[ACHIEVEMENT]`；日志落 `/sdcard/Download/jiaji_log.txt` |
| 2.7.1 | 空档补记修复（冻结/被杀后的时间不再只补回 20%）；新增 `c.freeze` 直接冻结/解冻通道（`cap_freeze`，24 点自动解除）；白名单应用禁止设额度与冻结 |
| 2.7.2 | 回执新增公共桥 `Download/jiaji_bridge/`（`Android/data` 被锁的机型可用）；日志改为**按天全量** + 跨天自动覆盖；`status` 新增 `shCalls/shPerMin/shLastMs`；targetSdk 降到 30（解除 Android 12+ 后台启动前台服务限制）；息屏时段 Shizuku 查询降到 5 分钟一次 |
