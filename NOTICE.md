# 致谢和分发边界

**感谢 [huacao59109/deploy-nabu-lx04](https://github.com/huacao59109/deploy-nabu-lx04)** 公开 LX04 部署经验。我们参考了[材料路径和校验值](https://github.com/huacao59109/deploy-nabu-lx04/blob/39b9cb866b4a94a80250de409265acc9e0d8ed84/scripts/prepare.py)、[Windows 刷机记录](https://github.com/huacao59109/deploy-nabu-lx04/blob/main/references/flashing.md)与分阶段检查思路。鲸鲸PA 独立实现了自己的 Android 客户端、Mac 网关和会话接入。两者的软件、配置和唤醒方案不同。上游 Nabu APK 与固件未随仓库分发。

### 大肥鱼角色署名与使用范围

原型「溟月」来自[上善无形](https://t.bilibili.com/1231980045693616162)，DeepSeek 女仆鲸鱼娘由 [ZipZipPipe](https://www.pixiv.net/artworks/148186519) 二次设计，见[原作许可说明](https://www.bilibili.com/video/BV1tE9XBbErS/)。Q 版角色和动画作者 **YunYueSama**，仓库 [YunYueSama/codex-deepseek-pet](https://github.com/YunYueSama/codex-deepseek-pet)。保留[上游完整署名许可](android/assets/licenses/whale/LICENSE)和[素材来源说明](android/assets/licenses/whale/ASSET_LICENSE.md)。

鲸鲸PA 重绘了部分表情和动作，剪辑、校色并制作透明动画，保留原有八组动画，已移除 0.22.0 新增的上游图集动画。**角色改编、衍生动画及预览图中的角色部分按 [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/deed.zh-hans) 共享**。请署名、注明改动、仅作非商业使用，并以相同方式共享改编内容。详见[完整署名和修改记录](android/assets/licenses/whale/PA.txt)。个别社区参考图的原始来源仍待核实。

独立原创代码和文档继续采用 [MIT](LICENSE)。角色、字体、模型和其他第三方内容遵循各自的许可。本社区项目不代表相关作者、小米或 DeepSeek 官方。

| 内容 | 来源与许可 |
| --- | --- |
| 鲸鲸PA 原创代码及文档 | [MIT](LICENSE) |
| 大肥鱼角色参考 | 作者 [YunYueSama](https://github.com/YunYueSama/codex-deepseek-pet)，经重新设计、生成表情动作、剪辑、去背景、校色与尺寸调整。保留[完整署名许可](android/assets/licenses/whale/LICENSE)、[素材边界](android/assets/licenses/whale/ASSET_LICENSE.md)与[修改说明](android/assets/licenses/whale/PA.txt)。角色原型、标志和更早的参考图不因本项目开源而获得额外授权 |
| 字形和早期参考 | Coiny 数字轮廓保留 [SIL OFL](android/assets/licenses/whale/coiny-OFL.txt)。DSEG、aora-bot、lx04-aura 和 phonebox 相关声明见 [licenses](android/assets/licenses)。许可文本中描述的其他项目资源不代表它们都在本项目中 |
| 端上推理 | [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)、WenetSpeech 关键词模型、Kotlin 标准库对应 Apache-2.0 材料与模型说明在 APK 的 assets/wake 下。[ONNX Runtime](android/assets/licenses/onnxruntime.txt) 和 [Silero VAD](android/assets/licenses/silero-vad.txt) 保留 MIT 声明。下载与校验见[准备脚本](android/prepare-wake.py) |
| Mac 端 | [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness)、[faster-whisper](https://github.com/SYSTRAN/faster-whisper)、[Whisper small](https://huggingface.co/Systran/faster-whisper-small)、[edge-tts](https://github.com/rany2/edge-tts)、FFmpeg 等另行安装。各组件及在线服务适用其自身许可或条款 |
| 恢复工具 | [Android Verified Boot](https://android.googlesource.com/platform/external/avb/) 的 [avbtool.py](recovery/x8f/public/avbtool.py) 保留 AOSP 文件头许可。X8F 两个只用于验签的公开参数来自[小米 2.30.116 参考固件](https://cdn.cnbj1.fds.api.mi-img.com/xiaoqiang/rom/x8f/payload_2.30.116_b69ca.bin)，不含签名私钥。使用者按需从相应来源自行获取系统固件、平台工具、Wine 和刷机工具 |

项目名称只用于区分本社区项目。各商标、厂商产品和服务由相应权利人持有。使用或再分发前请核对各自许可，尤其是角色衍生素材和商用场景。
