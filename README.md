# cutemod

面向 **Minecraft 1.21.11** 的 [Meteor Client](https://meteorclient.com/) 扩展插件（addon）。
包含移动辅助、快速挖掘、掉落物列表 HUD、AI 私信自动回复等模块。

- 作者：cuteac
- GitHub：<https://github.com/Cuteplayer647/cutemod-addon>
- 许可：GPL-3.0（见 [LICENSE](LICENSE)）

## 环境要求

| 项目 | 要求 |
| --- | --- |
| Minecraft | 1.21.11 |
| Java | 21 |
| 加载器 | Fabric Loader |
| 前置 | Meteor Client（1.21.11 对应版本）及其所需的 Fabric API |

本插件不额外依赖其他库。

## 安装

1. 按常规方式安装 Fabric Loader、Fabric API 和 Meteor Client，确认游戏能正常启动并打开 Meteor 菜单。
2. 从 [Releases](https://github.com/Cuteplayer647/cutemod-addon/releases) 下载 `cutemod-1.1.1.jar`，放入 `.minecraft/mods/`。
3. 启动游戏，在 Meteor Client 的模块列表中可以看到新的 **cutemod** 分类。

---

## 功能

所有模块都在 Meteor 的 `cutemod` 分类下：

| 模块 | ID | 说明 |
| --- | --- | --- |
| Animations | `animations` | 手持剑按住右键时显示原版格挡动画（纯客户端） |
| AutoReply | `auto-reply` | 私信关键词触发 AI 自动回复 |
| ElytraJump | `elytra-jump` | 贴地滑翔 |
| ItemList | `item-list` | 渲染距离内掉落物 HUD 列表（原版字体） |
| MovementFix | `movement-fix` | 静默转头时的移动方向修复（Hachimi / New） |
| NoFallPlus | `no-fall-plus` | 摔落伤害取消 |
| NoSlowPlus | `no-slow-plus` | 使用物品时的减速修改（Grim50 / NCP / Grim95 / Matrix / GrimAlink） |
| NoWeb | `no-web` | 蜘蛛网不减速（Grim / GrimMineable 含蜘蛛网内停止疾跑） |
| PacketMinePlus | `packet-mine-plus` | 快速挖掘 |
| Shaders | `shaders` | 实体着色器 ESP（OpenHachimi 同款效果） |

### 注意事项

- **MovementFix**：推荐使用 **New** 模式（保持镜头方向移动，按键位按静默朝向换算）；**Hachimi** 为旧移植实现。
- **Shaders**：已移植 OpenHachimi 的同款效果（贴图/纯色、Custom/Bloom/Default/Off 描边、发光/内发光、DEFAULT/GRADIENT/MARBLE/RAINBOW 填充、点阵、图片混合、第一人称手部、箱子类等）。`texture` 只控制是否保留原版贴图，实体类别颜色始终叠加。
- **Shaders 图片填充**：把 `shader.png`（或 `.jpg`）放到 `Hachimi/`、`meteor-client/` 或 `config/` 下即可；本插件没有内置默认图片。
- **NoSlowPlus**：GrimAlink 模式只对弓 / 食物 / 药水生效，其它物品仍按 Grim50 处理。
- **ElytraJump**：跨版本至 **1.20.5–1.20.6** 才能正常使用，其他版本可能引发回弹（rubber-band）。
- Grim 相关模块（NoSlowPlus、NoFallPlus、NoWeb 等）可能随 Grim 更新而失效。
- 部分模块移植 / 参考自 OpenHachimi 与 SlimefunHelper，详见文末致谢。

---

## 更新日志

### v1.1.1

- **Shaders**：完整移植 OpenHachimi 的 Shaders 效果——支持贴图 / 纯色、描边模式（Custom / Bloom / Default / Off）、发光 / 内发光、填充模式（DEFAULT / GRADIENT / MARBLE / RAINBOW）、点阵、图片混合和第一人称手部；新增箱子 / 末影箱 / 潜影盒、好友颜色等目标。
- **Shaders**：修复第一人称时自己的模型遮挡镜头、物品与末影水晶的贴图覆盖纯色、纯色模式未隐藏原版实体、遮罩深度与描边宽度、调试残留等问题。
- **Shaders**：开启 `texture` 时也会叠加实体类别颜色（原版贴图 + 半透明颜色填充 + 颜色描边）。

### v1.1.0

- **MovementFix**：重做 **New** 模式——保持镜头方向移动，把移动方向换算成静默朝向下的 WASD 按键并发送，修复静默转头时的移动方向、疾跑与冲刺跳；修复静默 rotation 保持结束瞬间的偏移。
- **NoSlowPlus**：新增 **GrimAlink** 模式——弓 / 食物 / 药水通过换手并延迟服务端回包来实现使用时无减速，其它物品按 Grim50 处理。
- **AutoReply**：Vanilla 模式会清理发送者名中的 `§` 格式码，以及聊天头像模组注入的 `[...]` 占位。

### v1.0.0

- 初始发布。

---

## ItemList（掉落物列表 HUD）

- 把渲染距离内能看到的掉落物列在 HUD 上，使用**原版字体**（不是 Meteor 自带字体）
- 支持：数量 / 距离显示、名称/数量/距离分色、排序（默认按文本长度）、行内左/右/中对齐、忽略物品、**优先物品置顶**（自定义颜色）
- 优先物品可选画 **Tracers 连线**（准星到物品，颜色同优先物品）
- 发现优先物品时可选 **聊天框提示**（自定义原版颜色、两端带实时乱码字符）并播放插件自带的**自定义提示音**
- 按 **F1** 隐藏 HUD 时列表一起隐藏

---

## AutoReply（私信 AI 自动回复）

识别别人发给自己的私信，匹配关键词后调用 AI 生成回复并私聊发回去。

### 私信模式

| 模式 | 说明 |
| --- | --- |
| `Vanilla` | 原版 `/msg` 私信格式（按翻译键识别，语言无关） |
| `3C3U` | 3c3u 服务器私信格式：`📨 [头像占位]||玩家ID ➡ 消息`（离线玩家 ID 的 `||` 前缀保留，回复用 `/m ||玩家ID 内容`） |

只处理**别人发给自己的私信**，不检查公屏。

### 设置分区（示意）

- **General**：`mode`（私信格式）、`cooldown`（全局冷却，默认 5 秒）
- **Keywords**：`keywords`（关键词列表）、`match-mode`（A 精确匹配 / B 包含匹配；一条消息命中多个时只取最靠前的）
- **Admin Accounts**：`admin-accounts`（管理员账户，可多个）：管理员发来的任何内容都会回复，并豁免“发送者违禁词”；把本机账号也填进去时自己的回显也会回复
- **AI Reply Forbidden Words**：`forbidden-words`（AI 回复违禁词：会写入提示词，回复中仍出现则替换成 `***`）
- **Sender Forbidden Words**：`sender-forbidden-words`（发送者消息中出现这些词就不回复，管理员豁免）
- **API**：`provider`（`DeepSeek` 预设 / `自定义` OpenAI 兼容接口）、`api-key`、模型 / Base URL 等
- **角色设定**：名字、人设、年龄、性别、性格、说话特征、是否承认自己是 AI 等可编辑的提示词部分

### 行为

- 发给 AI 的用户消息只有 `发件人ID: xxx` 和 `私信内容: yyy` 两行
- 回复最多 150 个字符，去掉换行/§ 代码并截断；全局冷却；AI 请求进行中不接受新请求
- 回复命令：Vanilla 用 `/msg <玩家ID> <内容>`，3C3U 用 `/m <玩家ID> <内容>`
- **短期记忆**：每个发送者保留最近 10 条会话（对方一条私信 + AI 一条回复合算 1 条），拼入系统提示词末尾。记忆按 **服务器地址 + 发送者原始 ID** 隔离，A 的记忆不会进入 B 的请求；只存内存，重开模块/重启游戏后清空

### ⚠️ API Key 安全说明

- 设置界面只显示 `未设置` / `***`，不能手动编辑，只能点“设置…”输入或“清除”清空
- 写入 Meteor 配置（`modules.nbt`）时做了一层 **XOR + Base64 混淆**（`enc:` 前缀），旧版明文值仍能读取
- **这只是防止在配置文件里一眼看到明文，不是真正的加密**（混淆密钥写在代码里）。请不要把 `meteor-client/modules.nbt` 或含 Key 的截图发给别人

---

## 常见问题

### 设置界面里的中文显示为空白 / 看不到？

这是 **Meteor 自带字体** 的问题：Meteor 默认开启自定义字体，默认字体不含中文字形，所以本插件的中文设置名/描述会显示不出来。

解决办法（任选其一）：

1. 在 Meteor Client 设置里找到 **Visual → `custom-font`**，把它**关掉**（改用原版字体）
2. 或者把 **Visual → `font`** 换成系统里支持中文的字体（例如 `Noto Sans SC`、`Microsoft YaHei`、`SimHei` 等）

### AutoReply 不回复？

按顺序检查：

1. 模块是否开启，`mode` 是否与服务器私信格式一致
2. `api-key` 是否已设置（显示 `***`），模型/Base URL 是否填对
3. `keywords` / `match-mode` 是否会命中；管理员账户是否填对
4. `sender-forbidden-words` 是否拦截了这条消息（管理员不受限）
5. 是否处于冷却中，或正在等待上一条 AI 回复
6. 游戏日志（`logs/latest.log`）里搜 `AutoReply:` 可以看到触发、回复、HTTP 错误等诊断信息

### 3c3u 的私信识别

3c3u 原始消息形如 `📨 [unknown player head]||玩家名 ➡ 内容`（`[unknown player head]` 是头像占位符，不是名字的一部分）。如果服务器改了私信格式，识别可能失效。

### 其它

- 请遵守目标服务器的规则；自动回复等自动化行为可能被部分服务器禁止
- 本插件为纯客户端插件

---

## 从源码构建

需要 JDK 21：

```bash
./gradlew build
```

构建产物在 `build/libs/cutemod-<version>.jar`。

---

## 致谢

- [Meteor Client](https://github.com/MeteorDevelopment/meteor-client) —— 插件运行框架
- OpenHachimi —— `AntiCheat` / `MovementSync` / `NoSlow` / `SpeedMine` / `NoFall` 等模块的移植来源
- SlimefunHelper —— `NoFall` 等模块的移植来源

## 许可证

本项目使用 **GNU General Public License v3.0（GPL-3.0）**，详见 [LICENSE](LICENSE)。

如果你修改本项目并对外发布（二进制或源码），必须同样以 GPL-3.0 开源并保留版权声明。
