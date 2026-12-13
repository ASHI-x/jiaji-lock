# 家机锁

个人设备管理工具：全屏锁定、应用计时、额度与冻结。

## 两种模式

- **监控模式**：计时统计、应用额度、到点冻结、跨天重置
- **仅屏障模式**：只用全屏锁定，不做计时

| 功能 | 监控模式 | 仅屏障模式 |
| --- | --- | --- |
| 全屏锁定 | 支持 | 支持 |
| 计时统计 | 支持 | — |
| 应用额度 | 支持 | — |
| 自动冻结 | 支持 | — |

## 依赖

1. Shizuku（冻结 / 解冻 / 焦点校正）
2. 使用情况访问（计时数据来源）
3. 悬浮窗（锁定页）

```bash
# 检查通道是否可用
am broadcast -n com.as.jiajilock/.PermReceiver \
    -a com.as.jiajilock.r.status -p com.as.jiajilock
```

> 所有数据只保存在本机，不上传。

<details>
<summary>常见问题</summary>

**Q：为什么不计时？**
使用情况访问没开，或者监控没启动。

**Q：跨天没解冻？**
Shizuku 掉线时会把名单记下来，等它恢复后自动补。

</details>

---

更多内容见仓库 README。

---
## 许可
- 源码：GNU AGPL-3.0（见仓库 LICENSE）
- 图标与插画：保留所有权利，禁止用于其他项目（见 NOTICE-assets.md）
- 问题反馈：GitHub Issues
