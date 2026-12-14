# 鲸鲸PA

把小米智能家庭屏 Pro 8 或小爱触屏音箱 LX04 变成一台能听、能说、能接着电脑上的对话继续聊的桌面助手。

**[后续升级计划](ROADMAP.md) · [第一次安装](docs/开始.md) · [Pro 8 刷机](docs/刷机-Pro8.md) · [LX04 刷机](docs/刷机-LX04.md) · [配对与验收](docs/部署与验收.md) · [下载 v0.22.0](https://github.com/DouDou-SSS/JingjingPA/releases/tag/v0.22.0)**

![鲸鲸PA 布局编辑器中的 Pro 8 卡通界面，左侧为鲸鲸，右侧为语音按键与字幕](docs/preview.jpg)

*布局编辑器预览。时间、电量、连接状态和对话均为示例。*

| 界面 | 用声音叫醒它 | 空闲 15 秒 |
| --- | --- | --- |
| 大肥鱼 | 「鲸鲸」或「大肥鱼」 | 角色继续活动，后方浮现可横竖切换的时钟 |
| 粒子 | 「小帕」 | 蓝黄色粒子聚成数字，换分时重新排列 |

两种界面都能按住说话、看字幕、重播、打断回答，新建或切换 DeepSeek Harness 会话。卡通页会区分思考和工具执行。小屏负责唤醒、录音、显示和播放，Mac 负责语音转写、连接会话、合成回复。配对后日常走 Wi-Fi，Mac 需保持运行。摄像头不参与。

## 新增 12 组待机动画

卡通页空闲时，鲸鲸会在时钟前哼歌、翻书、打盹再起身。每轮 12 组动作随机播放，穿插日常呼吸。轻触或唤醒可以随时打断。保留原有 8 组对话和基础动作，两款屏幕可分别调节全部 20 组动作的大小。

| 哼小曲 | 摇摆舞 | 打盹醒来 | 翻阅小书 |
| :---: | :---: | :---: | :---: |
| <img width="150" src="android/assets/mascot/whale/hum.webp" alt="鲸鲸哼歌"> | <img width="150" src="android/assets/mascot/whale/dance.webp" alt="鲸鲸跳舞"> | <img width="150" src="android/assets/mascot/whale/nap.webp" alt="鲸鲸睡下并起身"> | <img width="150" src="android/assets/mascot/whale/book.webp" alt="鲸鲸翻书"> |

[全部动作和素材来源](docs/卡通动画.md) · [后续几十组表情与付费语音计划](ROADMAP.md) · [角色署名与非商业许可](android/assets/licenses/whale/PA.txt)

## 让 DeepSeek 带你装

用有本机文件和终端权限的 [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness)，在 Mac 打开本项目文件夹，把下面一段发给它。首次使用请先看[图文入口和准备清单](docs/开始.md)。普通网页聊天可以讲解，不能直接操作 USB。

> 我要在自己的小米设备上部署鲸鲸PA，型号和系统可以先帮我只读确认。请先读 README.md、AGENTS.md 和 docs/开始.md，再按机型手册带我做。一次只接一台。先判断可否免刷，告诉我风险和回退条件。有需要我操作的地方只说一步，等我回答。没有我的明确授权不要写固件、清数据、切槽、停用系统组件或发起付费对话。装好后检查麦克风、默认桌面、禁用小爱、重启、Wi-Fi、两套唤醒词、连续对话和播报，列出尚未验证项。不要把我的密钥、设备编号和日志上传。

## 先判断需不需要刷机

| 机身型号 | 现有系统能用 | 需要恢复调试入口或重新刷机 |
| --- | --- | --- |
| **Pro 8 · X8F** | B 槽 2.30.212 / 409、已授权 USB 调试，直接[安装](docs/部署与验收.md)，再做[专用桌面四项](docs/Pro8-专用桌面.md) | [先试实体键](docs/刷机-Pro8.md)。只在已经解锁、B 健康、引导版本和分区都吻合时才考虑临时 A 槽。锁定的零售机没有通用解锁流程 |
| **LX04 · MT8167** | SP5.5、USB 调试可用，先检查网络调试风险，再[安装](docs/部署与验收.md) | [原厂机和已有 root ADB 的机型分流](docs/刷机-LX04.md)。原厂机可能需要 Windows。重刷 SP5.5 会清数据并改写引导区 |

**互相不能混刷。** 看底部铭牌，不能只凭屏幕尺寸认机型。只需更新软件时保留系统。项目没有提供完整救砖镜像。先确认备用入口、稳定供电、备份和风险，装好 PA 能返回桌面之后才停用小爱。停用更新会影响安全补丁，旧系统只建议用于可信的隔离网络。

## 从哪里继续

- [准备、下载与排障](docs/开始.md) · [安装、授权、联网和实机验收](docs/部署与验收.md) · [插件使用](harness/README.md)
- [Pro 8 停用小爱、屏保、定时睡眠、商店和更新及撤销](docs/Pro8-专用桌面.md) · [LX04 专用桌面及撤销](docs/刷机-LX04.md#只在-lx04-做的事)
- [构建 APK、修改布局、运行测试](docs/开发.md) · [隐私和安全](SECURITY.md) · [第三方声明](NOTICE.md)

公开版使用独立签名。若设备已有其他签名的同包名软件，不能直接覆盖，不要贸然卸载当前桌面。两款设备的适配依据来自此前实机经验。公开版另做了离线构建、材料和模拟流程校验，不能据此保证其他批次均可刷写。

## 致谢与许可

特别感谢 **[huacao59109/deploy-nabu-lx04](https://github.com/huacao59109/deploy-nabu-lx04)**。鲸鲸PA 的 LX04 部署参考了该项目的机型检查、SP5.5 材料来源、刷机准备和分阶段验收方法。本仓库不分发其 Nabu 应用、刷机包或专有工具。

### 大肥鱼角色署名与使用范围

原型「溟月」来自[上善无形](https://t.bilibili.com/1231980045693616162)，DeepSeek 女仆鲸鱼娘由 [ZipZipPipe](https://www.pixiv.net/artworks/148186519) 二次设计，见[原作许可说明](https://www.bilibili.com/video/BV1tE9XBbErS/)。Q 版角色和动画参考作者 **YunYueSama**，仓库 [YunYueSama/codex-deepseek-pet](https://github.com/YunYueSama/codex-deepseek-pet)。保留[上游完整署名许可](android/assets/licenses/whale/LICENSE)和[素材来源说明](android/assets/licenses/whale/ASSET_LICENSE.md)。

鲸鲸PA 重绘了部分表情和动作，剪辑、校色并制作透明动画，另从上游整身图集编排了待机动作。**角色改编、衍生动画及预览图中的角色部分按 [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/deed.zh-hans) 共享**。请署名、注明改动、仅作非商业使用，并以相同方式共享改编内容。详见[完整署名和修改记录](android/assets/licenses/whale/PA.txt)。个别社区参考图的原始来源仍待核实。

独立原创代码和文档继续采用 [MIT](LICENSE)。角色、字体、模型和其他第三方内容遵循[各自的许可](NOTICE.md)。本社区项目不代表相关作者、小米或 DeepSeek 官方。
