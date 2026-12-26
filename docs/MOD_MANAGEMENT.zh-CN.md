# Java MOD 启停管理

[English](MOD_MANAGEMENT.md) | **中文**

适用于 `acbric_api 0.3.10`。MOD 界面提供 Java/Fabric MOD 的启用与停用。**修改在下次启动生效；启动器与 API 必须来自同一发行版。** 不卸载当前进程中的类或 Mixin，不删除、改名或移动 MOD 归档。

## Java MOD 多语言描述

Java/Fabric MOD 的可选描述可以写在 `fabric.mod.json` 的 `custom.acbric.description` 下，而不改变标准 `description` 字段的兼容语义：

```json
{
  "description": "English fallback description.",
  "custom": {
    "acbric": {
      "description": {
        "en": "English description.",
        "chi": "中文描述。",
        "de": "Deutsche Beschreibung.",
        "fr": "Description française.",
        "jpn": "日本語の説明。",
        "kor": "한국어 설명.",
        "ru": "Описание на русском."
      }
    }
  }
}
```

键使用原版游戏语言代码，当前版本包括 `en`、`chi`、`de`、`fr`、`jpn`、`kor`、`ru`；Acbric 按当前游戏 Locale 选择，`zh`/`zho` 与 `chi`、`ja` 与 `jpn`、`ko` 与 `kor` 互为兼容标签。当前语言缺失或格式错误时先回退英文，再回退顶层 `description`，因此旧 Java MOD 无需修改。该描述用于原版 MOD 列表的 Fabric 条目和 Acbric 的 MOD 详情页；标准 Fabric metadata 本身仍只保存顶层单字符串。

## 使用方式

即使没有任何原版 MOD，Acbric API 和 Java MOD 行仍会显示；停用后的 Java MOD 在重启后仍可找到。Java 行不进入原版资源加载、应用或重载集合。

1. 打开游戏的 MOD 管理界面，找到标有 Fabric 的条目。
2. 点击该行的“停用”或“启用”。配置立即保存，状态显示“待重启停用”或“待重启启用”；再次点击可撤销。
3. 退出并重新启动整个游戏。停用后的条目仍在列表中，可以重新启用。

联机大厅面板也提供同样的操作，不需要退出大厅：点击大厅左上角的 `Acbric` 状态按钮，可查看 Java MOD（AcMod）与原生 MOD 的当前状态，并选择“下次启动停用/启用”。面板只写启用状态，不热重载。

原版“应用”“重载”“重置”“全部禁用”按钮仍只控制原版数据 MOD，不提交或撤销 Java MOD 选择。Java 条目不进入原版热重载集合。存档、MOD 配置和资源文件保留；缺少玩法 MOD 的存档是否可用仍由该 MOD 的设计决定。

状态区分本次已加载、入口初始化失败、已停用及下次启动的待生效操作。入口失败仅依据本次 Acbric 入口诊断，不能据此判定所有第三方入口、后台任务或玩法运行正常。

## 管理范围与依赖

- 支持有效 MOD 扫描目录直属的普通、小写 `.jar` 文件；外部发行是 `Acbric.exe` 同层 `mods`（`fabric.modsFolder`，与原生 MOD 根相互独立）；旧布局默认 `game/mods`，也识别 `fabric.modsFolder`。隐藏文件不作为候选。
- `acbric_api`、`fabricloader`、`airships`、`java`、`mixinextras` 为保护组件。嵌套 MOD、开发目录、多路径和外部类路径来源只读；通过父 MOD 管理其内嵌依赖。
- 预检查必需依赖 `depends`、版本、`provides` 别名和硬冲突 `breaks`。停用时先停依赖者，启用时先启依赖库；不自动连带修改其他 MOD。
- 检查父 JAR 声明的嵌套元数据，便于重新启用带内嵌库的 MOD。嵌套读取有深度、数量和大小限制。复杂候选版本选择、循环依赖组合和未扫描的外部来源不保证可在界面中逐项调整；最终依赖解析由 Fabric 执行。
- MOD 文件或配置在列表打开后被其他程序改动时，拒绝按旧快照写入，提示重新打开列表。无效、重复 ID、损坏或不可检查的归档会使该次管理清单不可用，原始文件保留，原因写入日志。

这不是完整 MOD 安装器或版本升级器；安装仍校验元数据并拒绝同名覆盖。删除、下载更新、自动修复依赖及热加载未包含在本版。

## 原版 MOD 内嵌 ACMOD

API 默认扫描本地与 Steam 下载的原版 MOD。只要原版 MOD 根目录存在 `AcbricMod/`，并在其中放置唯一一个小写 `.jar`，该原版行就显示“携带AcbricMOD”，同时提供“启用携带ACMOD”。点击后 API 校验 Fabric 元数据、复制到 Java MOD 文件夹并移除该 ID 的停用项；再次启动游戏后由 Fabric 加载。按钮随后显示“已启用”。

同名但内容不同的 JAR、损坏元数据、多个 JAR、受保护 ID 和链接路径都会拒绝或报告冲突，不覆盖现有文件。该功能已内置于 API，不需要另装 `acbric_embedded_mods`。

## 配套原版资源

停用 Java MOD 后，已解包在本地原生 MOD 根下 `<Java MOD ID>`（外部发行是 `Acbric.exe` 同层 `mods`）且具有有效 `.acbric-bundle.json` 归属记录的资源，在下次启动被屏蔽。普通原生启用偏好和资源字节不改写；重新启用 Java MOD 后恢复正常的原生启用判断，**不会强制打开玩家原来关闭的资源 MOD**。

屏蔽按目录归属判定，因此 `info.json` 的原生 ID 可以不同。旧版无归属记录的配套资源必须先按 [资源迁移说明](BUNDLED_RESOURCES.md) 显式迁移，界面不会假定这些目录已经安全停用。仅与 Java MOD 同名的独立原生目录不会自动被接管。手动移到其他目录的副本、缓存副本及没有归属记录的资源不属于该屏蔽机制。

## 配置与启动

位置：`game/config/acbric_mod_manager.json`。

```json
{
  "schemaVersion": 1,
  "disabledMods": ["example_mod"]
}
```

无文件等于没有框架停用项，读取不自动建文件。兼容只有 `disabledMods` 的旧式配置；未知字段、重复字段/ID、错误类型、受保护 ID、超过 64 KiB 或损坏 JSON 都拒绝，不自动重置。写入使用文件锁、快照冲突检查和原子替换；不支持原子替换的文件系统会报告失败。拒绝链接/特殊路径；这不是抵御恶意并发文件系统替换的安全边界。

Provider 定位游戏时读取配置，合并外部 `fabric.debug.disableModIds`，交给固定版本 Fabric Loader 0.19.3 在候选过滤阶段生效，早于依赖解析、入口与 Mixin 应用。**Loader 仍会扫描并解析归档元数据**：停用不保证损坏 JAR 或损坏元数据能够绕过启动错误。外部启动参数停用的 MOD 在界面只读，应修改启动参数。

启动快照与待重启配置分离，因此点击按钮不会改变本次代码清单、大厅检查和配套资源状态。无新版启动器时管理操作只读，避免界面保存了停用项却仍被旧启动器加载。

配置损坏导致无法启动时，关闭游戏，备份并修正文件；需要全部恢复时可显式改成空 `disabledMods` 数组。若仅停用依赖库导致 Fabric 报缺少依赖，应启回依赖库或同时停用依赖它的 MOD。框架不会静默绕过 Loader 的错误。

以上管理实现属于内部功能，不是稳定的公共 MOD API。启停不会验证第三方 MOD 的玩法、完整战役存档或任意组合的兼容性。
