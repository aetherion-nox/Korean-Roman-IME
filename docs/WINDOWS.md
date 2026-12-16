# Windows 系统输入法与共享核心

Windows 11 x64 版使用原生 COM TSF 文本服务。DLL 管理组合文本、选词和光标定位。词典由每用户一个 Java 进程在本机维护，使用回环地址和用户数据目录中的随机令牌通讯。组合响应和词典查询异步交给该进程。程序随安装包提供运行时。

Android 和 Windows 同时编译 `engine/src/main/java`。转写、模糊音、候选、词性、活用、词源、自建词条校验、JSON 交换、导入和 SQLite 索引规则均来自该目录。Android 使用系统 SQLite。Windows 使用 JDBC 适配同一个表结构、事务和 SQL，适配器在 `desktop/src/main/java/android`，仅参与桌面构建。Android 和 Windows 的运行时索引和个人数据存本机，各自独立维护。两平台可以用同一个原始 SQLite/JSON ZIP 词典，建议通过原始文件交换词库。

自建词典使用带 `version: 1` 和 `entries` 的 JSON。每条要求 `prototype`、`origin`，可选 `definition`、`part_of_speech`。使用设置里的导入导出与 Android、网页、EPUB 和 SRT 标注器交换词条。更新内置词库和卸载 Windows 版都保留个人词库。Windows 使用 `%LOCALAPPDATA%\KoreanRomanIME` 保存词典和索引。

共享逻辑的版本记录在 `engine/VERSION`。APK 和 Windows 安装包使用相同的数据源和指纹生成脚本，分别记录主词库及两个日语读音表。索引不兼容时会使用已保存的源文件重建。带来源版本标记的内置词库会跟随安装包升级。用户导入的词典以及升级前没有来源标记的词典会保留，可以在设置中选择恢复内置词库。Android 的包名、发布证书和数据路径沿用现有版本。

## 构建

需要 JDK 17、Android SDK 35（Android 端）、Python 3.12、CMake 3.23+、支持 C++20 的 MSVC x64 和 NSIS。两个平台从 `scripts/fetch-release-dictionaries.sh` 获取相同的固定词库。Windows 构建命令和安装注册检查见 [GitHub Actions](../.github/workflows/platform-builds.yml)。Android CI 构建未签名的常规产物。发布时沿用现有证书，将两种词库配置分别打包。

在 Windows PowerShell 中编译原生部分并运行共享测试：

```powershell
.\gradlew.bat :desktop:test :desktop:installDist
cmake -S windows -B out/native -A x64
cmake --build out/native --config Release
cmake --install out/native --config Release --prefix out/bin
```

## 验证范围

- JVM 测试覆盖共用转写、日语模糊音、活用和词源。桌面集成测试使用 Android 的词典样本，验证 SQLite 构建、查询、七种语体的活用面板数据、独立词尾、词源菜单、活用反查、自建词典校验与 JSON 往返。
- GitHub Actions 在 Windows runner 上使用 MSVC x64 构建 TSF DLL 和离线安装程序。已发布的安装包通过了该 runner 的安装、COM/TSF 注册和卸载检查。
- Windows 11 桌面上实际切换输入法、编辑器内组字、Chrome 地址栏的候选窗位置及面板的键盘和鼠标操作仍待交互验证。初版面向普通 x64 桌面进程，32 位进程、安全桌面、应用容器和触摸键盘未验证。

## Windows v1.0.1：桌面 TSF 预编辑与候选翻页

普通候选每页最多九条。韩语组字期间直接按主键盘 `-/_` 上一页、`=/+` 下一页，按实体键识别，不要求打出符号或按 Shift；无可翻页时保留组字、不输出符号。结束组字后才可正常输入标点。翻页绑定优先于冲突的分词设置，避免旧版保存的连字符继续进入组字缓冲区。可在「输入与快捷键」自定义翻页和快捷键；活用、词尾、候选与词源共用一键（默认 Space），打开设置独立，修改后自动保存。

在原有同步路径不可用时，已建立的组合文本可以申请异步锁来显示转换后的谚文，不再只通过定时器反复尝试同步锁。旧转换、焦点变化后的请求和提交后的预编辑均不会写回。没有按照应用进程名绕开 TSF，也没有改变只读或禁用上下文的规则。

**微信：** 微信可能在接受预编辑后立即终止组字。微信进程使用候选面板维护组字，在选词时通过 TSF 写入当前编辑器；写入前用选区与 ACP 复核插入点，SetText 失败时再尝试选区插入。无 Win32 光标时优先按焦点控件下沿定位面板，避免落到整个会话窗口角落。移动光标或切换编辑器会取消旧的组字，词典候选、词源和活用沿用桌面引擎。

输入模式仅通过 Windows 原生输入指示器与转换模式显示。词典引擎和 TSF 都不再向系统托盘添加图标。左键单击模式图标或按 Shift 切换韩英模式。右键单击模式图标，选择「设置」即可打开设置窗口。快捷键、开始菜单的 Korean Roman IME Settings 和系统输入法配置入口仍可使用。

**Windows 系统搜索：** 安装程序通过当前登录用户的 Explorer 启动搜索词典代理。安装时没有可用的 Explorer 会话时，代理将在下次登录启动。搜索进程通过已验证调用方身份的本地 RPC 使用同一个词典引擎；候选仍发布给宿主。SearchHost 的候选窗必须用同进程 `CreateWindowInBand` 落到搜索 Band 之上，普通置顶弹窗会被挡在搜索 UI 下面。任务栏的韩语模式图标与安装注册检查无法代替搜索框的端到端验证。[微软 IME 指南](https://learn.microsoft.com/en-us/windows/apps/design/input/input-method-editor-requirements)和[第三方 IME 文档](https://learn.microsoft.com/en-us/windows/apps/develop/input/input-method-editors)说明了宿主兼容性和数字签名要求。

## Windows v1.0.0

默认分词符号为半角单引号。它在韩语和独立字母模式下分隔正在输入的罗马字：`g'g` 可避免独立字母模式下 `gg` 合成一个紧音。普通输入和英文模式保留标点；连字符不再是默认分词符号。到「输入与快捷键」编辑分词符号，可以同时填写多个标点或留空关闭。配置保存在用户数据目录的 `separation-keys.txt`；旧文件和词典不需要迁移。可在「模糊输入」分别设置拼音、英语拼写和发音、韩语、日语及其细则。

### TSF 兼容性诊断

必要时在 `%LOCALAPPDATA%\KoreanRomanIME` 建立空白文件 `tsf-trace.enabled`，使用 WinDbg 或 DebugView 捕获以 `KoreanRomanIME TSF:` 开头的调试消息。日志只包含事件和返回码，移除标记文件即可关闭。测试微信文件传输助手时，用数字键选词并清空草稿，避免按回车触发发送。Windows CI 的构建和注册验证需配合应用内测试。

### 构建并发布

产品版本只由 `windows/VERSION` 定义；Java 界面、原生资源、安装程序与 Release 标识以它为准。旧版回环协议号是兼容性标识，不是产品版本。手动运行 `Android and Windows` 工作流时，只有在 `main` 勾选 `publish_windows` 才发布 Windows 正式版。自动跑的 Android 检查不发布 Android。

Windows 沿用原有 GitHub Actions 流程：构建并封装、验证安装和升级（包括旧 DLL 被占用）、检查 COM/TSF 注册并验证卸载。跟此前的 Windows 安装包一样，正式版安装包不带 Authenticode 签名；这一点在 Release 中标明。Android APK 的签名流程不变。Release 附带 SHA-256 校验文件。

## Windows v0.1.18

活用面板方向键切换复用已加载的活用数据与 GDI 绘图缓冲区。上下移动立即重绘高亮行，左右切换语体在可见行数不变时跳过窗口布局计算；保留原有分页、边界及提交规则。此更新不改变 Android 或共享词典版本。新增原生分页及方向键边界测试；实际桌面交互延迟仍需真机验证。
