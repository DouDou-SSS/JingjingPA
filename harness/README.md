# DeepSeek Harness 桌面接入

PA 作为本地组合包加载进 DeepSeek Harness Desktop。终端和日后的语音服务通过当前用户专用的 Unix 套接字提交文字。插件在同一个桌面 Host 内调用 Harness 原生控制器，工作区和会话由 Harness 持久化。插件没有 npm 运行依赖。

本机使用 DeepSeek Harness Desktop `0.2.2-rc.5` 和 Node.js `25.9.0` 验证。插件结构、声明依赖与卸载清理沿用官方教程。[第一个插件](https://github.com/deepseek-ai/deepseek-harness/blob/dsh-v0.2.2-rc.5/docs/user/develop/basic/index.zh.md) · [打包与安装插件](https://github.com/deepseek-ai/deepseek-harness/blob/dsh-v0.2.2-rc.5/docs/user/develop/basic/publish.zh.md)

## 在现有桌面端使用

桌面侧栏打开 **插件 → 添加插件**，填写 `~/JingjingPA/harness`，点击 **安装 → 立即启用**。本地目录安装会引用此开发目录，移动目录前应先停用插件。**启用 PA** 开关关闭后，套接字会关闭。已建工作区和会话仍由 Harness 管理。

```sh
cd ~/JingjingPA
node harness/pa.mjs status
```

`init` 首次登记 `~/LX04` 并创建首条原生会话，重复执行返回原绑定。使用 `status` 返回的 `active` 会话 ID 作为 `SESSION_ID`。音箱的录音转写作为普通输入，屏幕上的「新建会话」按钮调用新建操作。

```sh
node harness/pa.mjs send "$SESSION_ID" '请继续刚才的话题'
node harness/pa.mjs wait "$SESSION_ID" "$AFTER_SEQ" 30000
node harness/pa.mjs events "$SESSION_ID"
node harness/pa.mjs new
node harness/pa.mjs list
node harness/pa.mjs select "$SESSION_ID"
```

- `send` 回执的 `accepted` 表示已交入原生会话。将回执的 `afterSeq` 填入 `AFTER_SEQ`。遇到超时，先查原请求 ID 和原生事件，重试时复用同一 UUID 和相同文字。
- `wait` 返回该会话在游标后的助手消息，并区分 `idle`、`input-required` 和 `timeout`。该读取窗口以会话为范围。PA 的自动播报通过 `events` 分页读历史，以 `rpcId` 和最终完成的轮次匹配语音任务的回答。
- `new` 属于明确新建操作。它返回新 ID，并保留旧会话及历史。重试输入第一次打印的 UUID。会话切换后，提交到旧 ID 会被拒绝，仍可通过 `events` 查询旧记录。
- `list` 读取鲸鲸PA 工作区原生会话，包括桌面创建的会话、标题和归档状态。 `select` 只接受工作区内可续聊的会话，保存为 PA 当前会话。桌面权限和其他工作区的会话均由 Harness 自己管理。
- PA 新建会话使用工作区内修改权限。外部发送只接受工作区内修改或只读权限，且要求桌面审批。若在桌面改成完全权限，需要恢复到这两种预设之一才能继续通过 PA 输入。也可以对一个空闲、已打开的 PA 会话运行 `restrict SESSION_ID` 恢复为工作区内修改权限。
- 套接字位于 `DSH_HOME/pa-lx04/bridge.sock`，默认使用 `~/.dsh`。目录权限为 `0700`，套接字和绑定文件为 `0600`。这个接口信任同一 macOS 用户下的程序，适合由受控的 Mac 服务调用。

## 鲸鲸PA 的状态与工作区规则

工作区标题为「鲸鲸PA」。底层仍用 `~/LX04`、原工作区 ID、原会话绑定和原插件路径。首次初始化自动放置[规则文件](whale-rules.md)。升级已绑定的旧工作区时，先重载插件，执行 `node harness/pa.mjs setup`。它只补缺失的规则文件，并将原标题 LX04 改名。保留已有规则和其他自定义标题。

使用 `X-PA-View: whale` 的卫星在原有 HTTPS 轮询中获取 `X-PA-Phase`。插件只读取 PA 当前选中的、未归档的工作区会话，包含从桌面创建后在 PA 选中的会话。无活动返回 `idle`，处理请求为 `thinking`，有未完成的原生工具调用为 `working`。并行工具全部结束后恢复思考。切换会话期间丢弃旧读数。界面状态只传这三个值，正文不能触发工作表情。粒子页不请求这类状态。

正常时每 2 秒轮询。卡通页跟进任务时约每 0.5 秒一次，极短调用可能落在两次轮询之间。状态读取有独立的 450 毫秒超时，设备端 5.5 秒未刷新即丢弃提示。录音和播放优先，回答仍按语音任务的 rpcId 和最终结果匹配。网关、插件或设备缺少新版支持时，保留原语音链路。

## 验收

先确认 `node harness/pa.mjs status` 的工作区、当前会话和挂起状态，再按[实机清单](../docs/部署与验收.md#5-实机验收清单)逐项验收。开发者可以先跑[隔离测试](../docs/开发.md)。
