# Pro 8（X8F）从调试入口到专用桌面

[准备电脑](开始.md) · [安装与联网](部署与验收.md) · [停用小爱与更新](Pro8-专用桌面.md)

本手册基于一台已解锁、改过存储的 X8F（Android 9 / API 28）。同名产品也可能有不同的锁定状态、分区或版本。**普通未解锁的新机不保证可刷，本项目不提供解锁方法。** 只有匹配下文所有条件的机器才可考虑写 A。能用 B 的 USB 调试就直接安装。没有原 B 2.30.212 的完整镜像。两个槽共享 userdata，降级启动可能丢失数据。先备份并确认回退途径，写入存在无法启动的风险。

## 1. 先选风险最低的可行路径

1. B 能开机且 USB 已授权，直接进入第 6 节。上次确认 B 为 `_b`、`ro.mi.sw_ver=2.30.212`、构建 409。不要为重连 Wi-Fi 重刷。
2. 只有 MTP，先从小爱主桌面尝试下文的音量键入口。B 上这一入口未验证。若在 A 上已经有经确证未被 OTA 替换的 2.0.121，可跳过写镜像，先核对 B 回退条件再临时选择 A。不能只凭日期或槽号推断槽内容。
3. 确实需要重建 A，原 B 还可启动且用户已授权，才走第 2 至 5 节。没有前置条件就停在只读步骤。先前两次通用 Android 9 GSI 均反复重启，勿重复。禁止对本流程替换 preloader、lk、tee、logo 或 B，禁止格式化、重新锁定、关验证或拿整包写 system。
4. A 已在重启循环且 B 已知完好，优先按第 5 节只切回 B。若 Fastboot 不可达，保留现场和日志，需有针对该机的维修方案。

## 2. 离线准备与进入 Fastboot

从仓库根目录执行。准备只在 Mac 解包。记录输出的 WORK 完整目录，路径有空格。

```sh
export PA_RECOVERY="${PA_RECOVERY:-$HOME/Library/Application Support/JingjingPA Recovery}"
ADB="$PA_RECOVERY/materials/platform-tools/adb"
FB="$PA_RECOVERY/materials/platform-tools/fastboot"
python3 -B tools/kit.py verify
python3 -Bu tools/fetch.py x8f
python3 -Bu tools/kit.py x8f
```

把输出路径赋给 `A`，例如 `A="$PA_RECOVERY/work/x8f-实际后缀"`。只接受 [小米 2.0.121 完整 OTA](https://cdn.cnbj1.fds.api.mi-img.com/xiaoqiang/rom/temp/X8F/payload_2.0.121_183c2.bin)。对照 2.30.116 参考包提取的公钥校验元数据和整包签名，检查操作、五个镜像的大小和 SHA-256，以及 AVB 的 system 链和回滚索引位置 2。公钥来自参考包，未直接从 B 导出。

只接目标机，保持稳定供电。关闭 Wi-Fi，确认没有更新正在应用。先核对设备。首次使用时在设备正常开机、只有这台设备连接时运行下列命令。第一条只查 X8F 的 USB 身份，第二条仅在机主确认目标后把带盐摘要保存在本机。原绑定不会被覆盖。已授权 ADB 但无法用 MTP 识别时，两条命令均追加 `--serial "$S"`，`S` 取自[公共手册](部署与验收.md#2-选一台设备)。绑定本身不证明设备已解锁或可以刷机。

```sh
python3 -B tools/bind.py x8f
python3 -B tools/bind.py x8f --confirm
```

确认要重启进入 Fastboot 后，以下二选一。

- 有授权 ADB，按[部署手册](部署与验收.md)核对 `S` 和设备，执行 `"$ADB" -P 15141 -s "$S" reboot bootloader`。
- 只有 MTP，先让设备在正常启动状态，运行 `python3 -Bu tools/enter_x8f.py`。它按已记录的设备身份锁定当前 USB 物理口。请用户用正常菜单关机一次，保持连接，等用户回答。工具只在该口收到启动阶段的 READY 后请求本次 Fastboot，最长等 260 秒，不写分区。收费工具、邮箱验证码、拆机均非本流程依赖。仅有充电口、未匹配到身份或未收到确认时先停，不能假设已进入。

```sh
"$FB" devices
# 确认恰好一行且属于已绑定的设备，才执行下行。不要公开该值。
S=$("$FB" devices | awk '$2=="fastboot"{print $1}')
python3 -B tools/x8f.py "$A" --serial "$S"
```

USB 的 0e8d:201c 也可能出现在 Android 阶段。以 Fastboot 回应为准。脚本只收已记录设备，要求 `mico_x8f`、已解锁、原 B 引导版本后缀 20261112061633、当前 `_b`、B 可启动且 successful=yes、两槽、电池状态正常且至少 3850 mV、尺寸和下载上限吻合。A 当前在运行时会拒绝。不要改脚本跳过检查。

## 3. 仅在确需重刷并已授权时写 A

```sh
python3 -Bu tools/x8f.py "$A" --serial "$S" --write-inactive-a
```

逐个核对文件、复检 B，用固定 Fastboot 的 64M 分块写入。顺序及历史发送和写入对数如下。

| system_a | vendor_a | dtbo_a | boot_a | vbmeta_a |
| ---: | ---: | ---: | ---: | ---: |
| 27 | 6 | 1 | 1 | 1 |

检查 `$A/receipts/` 五份回执。工具对旧引导程序探测 super 的两行已知提示有严格匹配，见[回执校验](../tools/x8f.py)。其余失败、缺段、错目标或断线均停止。**脚本不会切槽。** 回执是写入应答，未做分区回读。失败时不切到 A，保留 B 和现场，重新核对当前槽。已有 receipts 目录会拒绝再次写。

## 4. 选择 A，开启系统调试

仅在 A 来源和状态确定且 B 正常时选择 A。写入和切槽分开执行，每条命令都要核对 OKAY 再继续。若只是试现存 A，先查 `getvar slot-unbootable:_a`、`getvar slot-successful:_a`，需分别为 no 和 yes，另需确认 A 版本。新刷 A 的成功标志要在首次启动后确认。

```sh
"$FB" -s "$S" --set-active=a
"$FB" -s "$S" reboot
```

同一次 Fastboot 仍可能报告旧槽，等下次启动复核。预期 A 为 2.0.121 / 271 userdebug。首次开机 ADB 曾短暂出现又变回 MTP。若初始向导要求联网或绑定，让机主在自己的设备上操作，完成后先关 Wi-Fi。旧包补丁日期 2021-09-05，尽量缩短联网时间，留意 OTA。勿接收账号、密码或验证码。

在**小爱主桌面**等超过 10 秒，10 秒内依次短按实体音量 **＋ ＋ － － ＋ －**。看到三个按钮只点第三项「打开系统设置」。到 Android 关于设备，连续点版本号开启开发者选项，再开启 USB 调试，机主核对本机授权提示。「开发测试 → 打开第三方 APP」曾显示黑屏。查 ADB、槽位、版本和启动完成情况。临时 A 槽必须保留小爱桌面和调试入口，先回 B 再完成正式部署。即使 A 已安装 PA 也需在 B 复核。

## 5. 切回 B 与故障处理

通过第 2 节已绑定的入口重新进入 Fastboot，不重新绑定，确认唯一序列号与型号。逐项检查。

```sh
for key in product current-slot version-bootloader slot-unbootable:_b slot-successful:_b slot-unbootable:_a slot-successful:_a; do
  "$FB" -s "$S" getvar "$key"
done
```

正常路径应是 `_a`、A 引导后缀 20260818050634，两个槽 unbootable=no、successful=yes。A 循环重启时允许 A 未成功，但只在已核对本机和 B 原先完好、B unbootable=no 且 successful=yes 时选回 B。若已经在 B，不要重新选择 B。保持供电，分步执行。

```sh
"$FB" -s "$S" --set-active=b
"$FB" -s "$S" reboot
```

B 可能先 MTP 再 ADB unauthorized，等机主核对 RSA。按[部署手册第 2 节](部署与验收.md#2-选一台设备)重新取 USB 序列号并 inspect，确认 `_b`、2.30.212、API 28、USB 授权及 PA 权限。切槽会重置成功标志，等待 Android 稳定启动后若需再次维护再核查。此前实机继承了 A 的调试开关、APK 与配对文件。OTA 有机会覆盖另一槽，升级后这些结果均需重新确认。不要主动 OTA 验证。

## 6. 在 B 槽完成 PA 交付

无论从可用的新机直接部署，还是从 A 返回 B，都要完成以下步骤。

1. 按[部署与验收](部署与验收.md)第 1 至 4 节核对 Mac、USB、构建 409，安装 PA、配对、授予麦克风权限、设为 HOME，启动或复用 X8F 网关。
2. 按[专用桌面四项配置](Pro8-专用桌面.md)先保存本机原状态，再停用小爱桌面与屏保、关闭定时睡眠及屏保、停用应用商店和系统更新，正常重启验收。快照留在本机。
3. 返回[实机验收清单](部署与验收.md#5-实机验收清单)。未验证的长待机、真人听感与生产模型分别列出。重新刷机或恢复出厂后从第 1 节重新判断，不假设停用状态还在。
