# Pro 8 装好 PA 后的四项必做配置

[从新机开始](刷机-Pro8.md) · [安装、配对和默认 HOME](部署与验收.md#3-安装配对与桌面) · [完成后继续功能验收](部署与验收.md#5-实机验收清单)

适用范围为已授权 USB 调试的 X8F / mico_x8f，Android 9（API 28），用户 0，稳定版 B 槽 2.30.212 / 409，鲸鲸PA 公开版 0.23.0。**新装、恢复出厂或重刷后的最终交付必须包含本页。** 仅升级 APK、换证或重连网关时优先只读核对，保留已有设置。

| 交付项 | 工具实施内容 | 现场验证 |
| --- | --- | --- |
| 1. 停用小爱桌面和独立屏保 | 按用户停用 `com.xiaomi.micolauncher` 和 `com.xiaomi.mico.screensaver` | HOME 与实际前台均为 PA，设置页从最左侧向右回到 PA |
| 2. 关闭定时睡眠和 Android 屏保 | 只把全局 `mico_sleep_moded` 中的 `tsm` 改为 false，用户 0 的 secure `screensaver_enabled` 设为 0 | 旧起止时间可以保留，定时开关关闭。保留电池供电时的独立息屏偏好 |
| 3. 停用两条更新路径 | 停用 `com.xiaomi.mico.appstore` 和 `com.xiaomi.mico.romupdate`，全局 `ota_disable_automatic_update` 设为 1 | 重启后仍停用，无相关待执行闹钟和作业。不用真正升级来测试 |
| 4. 设 PA 为唯一日常入口并验收 | 第 3 节的 `home` 先设 PA 为默认桌面，本页检查后再停用小爱。保留备用桌面、设置、音频服务、Wi-Fi 和蓝牙 | 正常重启、15 秒粒子时钟、语音唤醒、Wi-Fi 连通、长待机分别记录 |

四个包只按用户 0 停用，定时睡眠和 OTA 自动更新是全局设置。原小爱界面、原厂屏保、应用商店及升级入口会不可用，经这些渠道分发的安全补丁也会停止。底层语音服务仍保留，未改系统分区或底层升级引擎。恢复出厂、切槽、系统变化或人工恢复后须复核。不要将本流程套用到 LX04。

## 1. 在稳定版 B 槽准备

1. 新机先按[机型手册](刷机-Pro8.md)确认能否进入 B 及授权 ADB。**A 槽临时系统必须保留小爱，音量键入口依赖它。** 两槽共享用户数据。若已停用小爱，后续需依赖原桌面找回调试入口时，在仍可用的 B 槽先恢复桌面组。不要提前关 USB 调试。
2. 在 B 槽按[部署手册](部署与验收.md)完成安装、配对、麦克风授权和 `home x8f`。启动或复用第 4 节的 X8F 网关。确认 PA 能显示、右上角齿轮能打开小米设置、返回键或 Home 可返回 PA，USB 救援入口可用。选「切换形象」进入粒子模式并开启语音唤醒。不要在系统正在更新、安装软件、通话或处理请求时操作。
3. 只连这一台，稳定供电。每个新终端按部署手册设置 `PA_RECOVERY`。以下命令在仓库根目录逐条运行。任何身份、版本、默认桌面、前台、备用入口或设置异常都先停下核实。

```sh
ADB="${PA_RECOVERY:-$HOME/Library/Application Support/JingjingPA Recovery}/materials/platform-tools/adb"
"$ADB" -P 15141 devices -l
S=$("$ADB" -P 15141 -d get-serialno)
python3 -B tools/pa.py inspect x8f --serial "$S"
python3 -B tools/pa.py standby x8f --serial "$S"
```

最后一条**只读**，列出待变更项。若首次使用尚无睡眠配置，通过小米设置打开睡眠模式页面，确保退出当前睡眠，关闭「定时开启睡眠模式」并返回 PA 后再读。若格式仍未知，保留原值，不整段套用别人的 JSON。已全部符合时直接复查，不补造历史快照。

## 2. 应用并保存恢复依据

机主已授权本机完整部署并了解上述影响时执行。仅请求检查时停在第 1 步。

```sh
python3 -Bu tools/pa.py standby x8f --serial "$S" --apply
```

[工具](../tools/standby.py)先在 `~/Library/Application Support/PA X8F/standby/before-随机后缀/` 保存 `standby.json` 和 `standby.sha256`，回读成功后才写设备。保存输出中的快照路径，目录留在本机。快照绑定 USB 身份摘要和构建，记录三个开关和四个包的原状态。仅写不同项，每项回读，最后停用小爱桌面。相同状态再次执行不会写入或覆盖快照。工具不会重启设备。

断线、回读失败或部分完成时立即停止。保留首次快照，重新确认唯一设备后只读核对。根据差异决定是否按第 4 节恢复，不自动再写。若在写入中断后另做过有授权的变更，分别保留各次快照，恢复时从最新一份开始。

## 3. 重启与验收

1. 配置回读一致后，在稳定供电、可重新授权且已获准重启时执行一次正常重启。不要改系统时间。等待桌面自行出现，不发 Home、不手动启动 PA，以免掩盖启动失败。

```sh
"$ADB" -P 15141 -s "$S" reboot
```

2. 等设备恢复，重新核对 USB 序列号与原机一致、启动完成。保留原 `S`。下面的 `--verify` 只读，要求配置、默认桌面、实际前台及电源状态符合预期，并检查活动闹钟和作业，不会替你重启。

```sh
"$ADB" -P 15141 -d get-serialno
python3 -B tools/pa.py standby x8f --serial "$S" --verify
curl -fsS --max-time 3 http://127.0.0.1:18450/state | python3 -c 'import json,sys; s=json.load(sys.stdin); print(s["online"],s["applied"],s["layout"]["idle"])'
```

3. 确认工具报告屏幕点亮、系统屏保关闭、无这四个包的待执行闹钟和已登记作业。查询报错或格式无法识别时保留现场核查。网关期望 `True True 15`。在设备检查 15 秒后清屏聚成时钟，跨分钟时间正确。点亮助手，齿轮进设置，**从屏幕最左边缘向右滑**返回。停用小爱后，设置页的底边上滑可能没有反应。
4. 检查 Wi-Fi、蓝牙和音频。拔 USB 后确认仍能读取会话列表，粒子页说「小帕」听到「我在」，不下达命令，待它自动回到时钟。真实问答按[完整验收表](部署与验收.md#5-实机验收清单)另测。连续自然待机数小时，尽量跨过旧睡眠及更新时段。按机主安排观察，未覆盖就写待验，不把短测当成整夜通过。

## 4. 应急与回退

PA 界面异常但 USB 已授权时，可先用 `"$ADB" -P 15141 -s "$S" shell am start -W -n local.pa.lx04/.MainActivity`。需要恢复时，重新检查目标，使用这台机器本次生成的真实快照路径。恢复无需 PA 正常运行，仍检查 USB、型号、版本、槽位、用户、快照校验和当前值。经授权后只选下列一条。

```sh
SNAP="$HOME/Library/Application Support/PA X8F/standby/before-替换为实际后缀/standby.json"
# 仅原桌面、屏保及定时睡眠
python3 -Bu tools/pa.py standby x8f --serial "$S" --restore "$SNAP" --scope desktop
# 仅应用商店和系统更新
python3 -Bu tools/pa.py standby x8f --serial "$S" --restore "$SNAP" --scope updates
# 两组一起恢复
python3 -Bu tools/pa.py standby x8f --serial "$S" --restore "$SNAP"
```

恢复只回退本次变更，保留其他睡眠偏好和 PA 默认 HOME。按需正常重启后核对原状态。若明确要改回小爱作为默认桌面，先确认原启动器已启用且可解析，再单独按部署手册第 2 节记录的原 HOME 恢复。若原为选择器，使用系统默认应用设置。恢复前切勿卸载 PA。没有相应快照时先核对该机历史记录，不要借用其他机器的快照。
