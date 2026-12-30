# HyperDuo

把状态栏里的 **Wi-Fi、移动信号和电量** 合并成一个圆环或胶囊。可以在里面放时间和双卡信号，也可以在旁边显示充电功率和电池温度。

| 圆环 ⇄ 原生电池 | 胶囊 ⇄ 原生电池 |
| :---: | :---: |
| ![圆环随下拉变成系统电池，收起后复原](https://raw.githubusercontent.com/yixing233/HyperDuo/main/docs/images/1.8.0/shade-ring.gif) | ![胶囊随下拉变成系统电池，收起后复原](https://raw.githubusercontent.com/yixing233/HyperDuo/main/docs/images/1.8.0/shade-capsule.gif) |

小米 14 实机录屏，截取状态栏并放慢播放。下拉时切换为系统电池，收起后恢复原布局。

## 支持范围

安装需要 **Android 10 及以上版本**和支持 **libxposed API 102** 的 LSPosed。完整回归测试使用小米 14（HyperOS 4，Android 17）。

| 系统 | 维护计划 |
| --- | --- |
| **HyperOS 4** | 重点维护，优先修复问题。 |
| **HyperOS 3** | 尽力兼容，根据反馈跟进具体问题。 |
| **HyperOS 1、2** | 保留基础兼容，部分功能可能无法使用。 |
| **MIUI** | 保留现有兼容代码，停止主动适配。 |

不同系统的状态栏实现有差异。MIUI 上可能出现图标重叠、背景不透明或网络类型缺失。后续如果有对应设备可供验证，或社区提供经过实机验证的补丁，可以重新评估相关问题。

## 安装与升级

1. 从[模块仓库](https://github.com/Xposed-Modules-Repo/io.github.yixing233.hyperduo/releases/latest)或[主仓库](https://github.com/yixing233/HyperDuo/releases/latest)下载 APK 并安装。
2. 在 LSPosed 中启用 HyperDuo，作用域只需勾选 **系统界面**（`com.android.systemui`）。
3. 重启系统界面，从桌面打开 HyperDuo，开启「启用三合一图标」。日常修改设置会实时生效。

从 1.7.4 或同签名的 1.7.5 测试版升级到 1.8.0，可覆盖安装并重启系统界面。1.3 及更早版本使用旧包名 `com.hyperduo.trio`，设置无法自动迁移。卸载前请先记下旧设置。

## 第一次配置

- **首页**　选择圆环或胶囊，轻点预览选择位置，长按组件编辑参数。把 Wi-Fi 弧排在网络类型前面，离开 Wi-Fi 后就会显示 4G 或 5G。
- **组件 → 充电闪电**　选环外、轮廓或内嵌闪电，可以在充电时保留电量数字。
- **组件 → 控制中心**　打开「控制中心使用原生电池」即可使用上图的过渡效果。系统不提供下拉进度时会直接切换。也可以单独设置上下两行读数。
- **组件 → 电量显示策略**　在圆环中部添加电量数字后，可以设置低电量时优先显示电量。

## 双卡分别显示 5G

![双卡并排，两个 5G 标签分别靠近各自信号柱的左上方](https://raw.githubusercontent.com/yixing233/HyperDuo/main/docs/images/1.8.0/dual-sim.png)

在「组件 → 移动信号」选「双卡并排」，关闭「仅显示上网卡」。然后把「组件 → 网络类型」设为环外，打开「网络类型显示在信号上方」。左边是卡一，右边是卡二。

## 没有生效？

「已激活」表示管理器已连接框架。请检查系统界面作用域、模块开关和首页开关，确认安装后已重启系统界面。仍无变化时，检查是否有其他模块同时修改状态栏。

反馈问题时，请附上机型、系统版本、模块版本和复现步骤。可在「关于」中开启调试日志。

[完整设置指南与实机截图](https://github.com/yixing233/HyperDuo#使用管理器) · [反馈问题](https://github.com/yixing233/HyperDuo/issues) · [源码](https://github.com/yixing233/HyperDuo) · [GPL-3.0](https://github.com/yixing233/HyperDuo/blob/main/LICENSE)
