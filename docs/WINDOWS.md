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

## Windows v0.1.18

活用面板方向键切换复用已加载的活用数据与 GDI 绘图缓冲区。上下移动立即重绘高亮行，左右切换语体在可见行数不变时跳过窗口布局计算；保留原有分页、边界及提交规则。此更新不改变 Android 或共享词典版本。新增原生分页及方向键边界测试；实际桌面交互延迟仍需真机验证。
