# 自动化测试与复现

## v0.1.7 候选展示和持续大写

- Debug APK 构建、JVM 单元测试和 Lint 通过。
- Android 9 模拟器的 Ruby 与词典设备测试执行 13 项，其中 11 项通过，整库和百万条压力用例因未提供词典文件而跳过。验证相邻候选的虚线、滚动时的绘制、展开面板的自动换行和点选及长按。
- 拼音排序用两个不同的完整匹配测试。验证完整匹配优先，同音异字保留，衍生词按汉字前缀分组，组内按字数由少到多排列。覆盖带调拼音、混种词和关闭拼音匹配。
- 同一组谚文与词源只显示一张候选，详情可查到两条来源不同的释义。大写键连续输入和符号页切换后保持开启，再点一次恢复小写。
- 飞行模式下的系统输入法端到端测试通过，覆盖展开面板后点选提交、连续输入两个大写字母、切回小写，以及原有长按菜单、词源输出和活用。

## v0.1.6 词典导入

- Debug APK 构建、JVM 单元测试和 Lint 通过。新增回归覆盖纯汉字词的空格分段、补充平面汉字、多个词源和字数不匹配。
- 同一台 Android 9 x86_64 模拟器使用网页标注器 v1.1.18 发布的 56,555 条 `hanja_dict.db`，以旧版、新版、新版、旧版的顺序进行清空应用数据后的导入。计时覆盖应用复制词典和建立索引。

| 轮次 | 版本 | 导入用时 |
| --- | --- | --- |
| 1 | v0.1.5 | 130.088 秒 |
| 2 | v0.1.6 | 94.532 秒 |
| 3 | v0.1.6 | 98.067 秒 |
| 4 | v0.1.5 | 98.097 秒 |

- 每轮通过拼音、外来语、同形词及混种词反查。新版另通过合成词典的 ZIP、DB 替换和分隔词组查询回归。
- 首轮明显慢于后续轮次。新版两次约 95–98 秒，旧版末轮约 98 秒，本次样本不足以确认明显提速。吾里言泉百万条整库尚未实测。
- [构建和完整对照日志](https://github.com/aetherion-nox/Korean-Roman-IME/actions/runs/46111241986)

## v0.1.5 键盘尺寸和活用

- Debug APK 构建和 Lint 通过。JVM 活用回归覆盖表内 11 种示例词干和常用词尾，包括해라体、可能形、名词化和禁止形。
- Android 9 模拟器 8 项通过，2 项整库及压力测试因没有输入文件而跳过。覆盖上移 160–240 px、拖动保存、候选和词典导入。
- Debug APK 的 SHA-256 为 `5cc40a3cfad2e50000d804d8fd5dc4935150e92785bf5f37e167f6307d37cb59`。

## v0.1.4 分隔词组、导入和分字

- Debug APK 构建、Lint 和 JVM 测试通过。覆盖 1959／2000 式独立紧辅音、音节切分以及空格、连字符和间隔号词条。
- Android 9 模拟器设备测试共 10 项，其中 8 项通过，2 项整库及压力测试因没有输入文件而跳过。使用构造的 DB 复现可选原始记录缺少 `writtenForm` 和 `val` 的情况，并验证导入、反查、词源和重建。验证分隔词组的来源和纯外来语不可随意切分，以及键盘上移范围和拖动保存。
- 吾里言泉整库和实体手机的性能仍待验证。Debug APK 的 SHA-256 为 `73ecf70a0d9e6cc4b7a84b1e41a5a5b08638d77396f973c817abecbe999d49d4`。

## v0.1.3 逐字候选与符号键盘

- Debug APK 构建及 Lint 通过。7 项 JVM 测试通过，覆盖汉字逐字对齐、补充平面汉字、两种罗马字和连音分列，以及外来语与混种词分段。
- Android 9 模拟器飞行模式已安装并启用系统输入法，5 项原生组件测试通过。覆盖候选三行对齐、外来语标注居中、符号页切换及长按动作、大写、64 px 初始偏移、拖动时实时移动、96 px 上限及松手保存。模拟器的窗口管理服务在 UiAutomator 运行期间退出，本版完整编辑框手势流程仍待复测。
- Debug APK 签名验证通过。SHA-256 为 `311f3b2e146c483de2d537b5fe5e4c64a904fa7a8e395bfd2833589cf3c607c5`。

## v0.1.2 三行候选

- Debug APK 构建、JVM 测试和 Lint 通过。JVM 检查了 1959 式与 2000 式、连音候选、多词间距及纯拉丁字回退。
- Android 9 模拟器通过 3 项设备测试。绘制测试验证三行互不重叠，保留混种词分段和纯谚文候选的下方罗马字。键盘位置调节与大写键回归通过。
- Debug APK 的 SHA-256 为 `9fec5b6cc3e74a2c09d5c3fbec2f959efa0bc0e8315057744785e222b198c624`。

## v0.1.1 键盘位置

- 构建、JVM 测试和 Lint 均通过。
- Android 9 模拟器通过 3 项设备测试。系统键盘打开时，滑块从默认 16 dp 调到 0、32，再调回 16 dp，工具栏的屏幕位置按对应距离移动。测试还验证了调节值可从设置中读回，以及 Ruby 排版和大写键回归。
- Debug APK 的 SHA-256 为 `c4d5936e476d510acc02e9dfe3866ed352aa368ac81773e1617e41b91ff615d2`。与 v0.1.0 使用不同的调试签名。

## v0.1.0 验证记录

## 运行环境

使用 Gradle 8.9、Android Gradle Plugin 8.7.3、JDK 21 和 Android SDK 35 构建 Debug APK。设备测试使用 Android 9（API 28）AOSP x86 模拟器。在设备流程中开启飞行模式并关闭 Wi-Fi 和蜂窝数据，`dumpsys connectivity` 报告无默认网络。

## 测试结果

Gradle 的构建、JVM 测试和 Lint 均通过。最新 Debug APK 在 Android 9 模拟器的飞行模式下通过系统输入法端到端测试，测试用时约 182 秒。测试包括键盘直输、回车提交与搜索、三个来源、词源菜单、活用及汉谚混写开关。

## 验证项目

| 项目 | 覆盖范围 |
| --- | --- |
| JVM 单元测试 | 5 组。遍历 1959 式全部 11,172 个现代韩文音节。两套双辅音和独立字母、2000 式发音候选、源词形对齐、多义项导致的不同活用。 |
| Android 原生 Ruby 与键盘 | 绘制固有词和混种词候选，实测上方标注和主体分离、主体基线对齐及高度固定。组件测试验证大写键提交大写并恢复。 |
| 程序内导入 | 官方结构的合成 ZIP、由上游原始导入器生成的合成 DB。检索覆盖简繁汉字、拼音多音字、无声调输入、俄语词源、前缀、同形词及词性。检测无效替换、重建和删除。 |
| Android 系统文件选择器 | 从系统 Downloads 选 ZIP，应用收到文档 URI，导入词典并报告索引就绪。 |
| 系统输入与飞行模式 | 系统启用及切换、无词典时组字、双辅音、独立字母、英语、数字和标点。验证回车确认、空缓冲区搜索动作、普通点选、长按输出和活用菜单。 |

## 真实词典和构建校验

- 国立国语院 2026-11-19 官方 JSON ZIP 在 Android 模拟器上完成导入，共 56,555 条。对完整索引验证了 `jingji`、`computer` 和 `sudo` 对应的同形词。首次完整导入和查询的设备测试用时约 5 分 34 秒，环境为无硬件加速的软件模拟器。
- 上游 v1.1.18 发布的 `hanja_dict.db` 为 2026-09-19 词典，原库 56,555 条。完整库设备回归期间模拟器进程退出。另从同一发布库抽取 18 条原始记录，保留词条、词义及活用关系。该样本在最新 APK 上成功导入，并通过 5 组反向查询，包括两种真实混种词。
- 百万条合成导入用例和生成脚本随项目提供。本次设备验证覆盖 56,555 条的完整官方 ZIP。百万条压力用例仍待运行。
- Debug APK 通过签名验证。SHA-256 为 `9df39212c3e858efb45287f93326bab6838ffc33c64e52aaa971d35e33fd49b3`。
- Android 16 的软件模拟器未完成启动，本次设备结果覆盖 Android 9。实体手机和不同厂商系统版本仍待验证。

## 复现

构建并运行 JVM 测试和静态分析。

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

启动一个测试用 Android 模拟器。脚本会安装 Debug APK 和测试 APK、将本输入法设为当前输入法并开启飞行模式。文件选择器回归使用英文系统界面，每次为测试 ZIP 分配独立的文件名。最新 APK 使用新文件名从系统下载目录复测通过。

```sh
scripts/test_on_emulator.sh
scripts/test_on_emulator.sh /path/to/official.zip /path/to/hanja_dict.db
```

合成小词典位于 `app/src/androidTest/assets`。使用 `scripts/make_test_dictionaries.py /path/to/korean-web-annotator` 可重新生成 ZIP，并用固定版本的上游导入器生成 DB。

百万词条的测试 ZIP 可用 `python3 scripts/make_stress_dictionary.py stress.zip` 生成。将文件传入已安装 Debug 版本的私有测试目录，然后单独调用该用例。

```sh
pkg=io.github.aetherionnox.koreanroman
adb shell "run-as $pkg mkdir -p files"
adb shell -T "run-as $pkg sh -c 'cat > files/stress.zip'" < stress.zip
adb shell am instrument -w -e class "$pkg.DictionaryOnDeviceTest#millionEntryFixture" \
  -e stressFile stress.zip "$pkg.test/androidx.test.runner.AndroidJUnitRunner"
```
