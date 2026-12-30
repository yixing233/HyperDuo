# 1.8.0

## 功能添加

- **充电指示样式**　在「组件 → 充电闪电」选择环外、轮廓或内嵌闪电，也可以只用颜色提示充电，或保留系统闪电。升级后默认沿用原来的组件排序。
- **充电状态切换动画**　在「组件 → 充电闪电」调整自绘闪电的大小、间距和配色。切换「正常」「充电」「快充」预览，可看到闪电出现、变色和收回。

| 闪电位置 | 圆环 | 胶囊 |
| --- | :---: | :---: |
| 环外 | ![圆环的环外闪电](https://raw.githubusercontent.com/yixing233/HyperDuo/main/docs/images/1.8.0/ring-outside.png) | ![胶囊的环外闪电](https://raw.githubusercontent.com/yixing233/HyperDuo/main/docs/images/1.8.0/capsule-outside.png) |
| 轮廓 | ![圆环的轮廓闪电](https://raw.githubusercontent.com/yixing233/HyperDuo/main/docs/images/1.8.0/ring-outline.png) | ![胶囊的轮廓闪电](https://raw.githubusercontent.com/yixing233/HyperDuo/main/docs/images/1.8.0/capsule-outline.png) |
| 内嵌 | ![圆环的内嵌闪电](https://raw.githubusercontent.com/yixing233/HyperDuo/main/docs/images/1.8.0/ring-inline.png) | ![胶囊的内嵌闪电](https://raw.githubusercontent.com/yixing233/HyperDuo/main/docs/images/1.8.0/capsule-inline.png) |

- **控制中心使用原生电池**　在「组件 → 控制中心」开启后，下拉时圆环或胶囊随手势变成系统电池。系统不提供下拉进度时会直接切换。（#32、#51）
- **单独设置控制中心读数**　在「组件 → 控制中心」为上下两行分配充电功率、温度、电流或电压。只显示一项时，读数自动居中。（#39）

| 圆环 ⇄ 原生电池 | 胶囊 ⇄ 原生电池 |
| :---: | :---: |
| ![圆环随下拉变成系统电池，收起后复原](https://raw.githubusercontent.com/yixing233/HyperDuo/main/docs/images/1.8.0/shade-ring.gif) | ![胶囊随下拉变成系统电池，收起后复原](https://raw.githubusercontent.com/yixing233/HyperDuo/main/docs/images/1.8.0/shade-capsule.gif) |

小米 14 实机录屏，截取状态栏慢放。下拉时看功率和温度如何随电池移动，收起时恢复原布局。

- **双卡并排**　在「组件 → 移动信号」选择双卡并排，再将「组件 → 网络类型」设为环外，打开「网络类型显示在信号上方」。（#8、#57）

![双卡并排，两个 5G 标签分别靠近各自信号柱的左上方](https://raw.githubusercontent.com/yixing233/HyperDuo/main/docs/images/1.8.0/dual-sim.png)

- **低电量时优先显示电量**　先在圆环中部加入电量数字，再到「组件 → 电量显示策略」开启。电量回升到阈值以上后恢复原来的显示顺序。（#68）

## 功能修复

- **超级岛与图标间距**　改善超级岛出现、收起时图标和读数相互遮挡的问题。切换圆环和胶囊后，水平偏移也会保留。（#4、#43、#67、#69）
- **时钟和系统图标**　修复熄屏后胶囊时间可能停在上一分钟，以及切换布局后系统时钟或信号图标未及时恢复的问题。（#61、#70、#71）
- **电量数字和网络类型**　改善大字号、粗字重和满电三位数字的排版。环外标签过高时会缩放适配，双卡的 5G 标签靠近各自较低的信号柱。（#54、#64、#65、#66）

## 功能变更

- **首页和组件页**　在首页调整布局和组件优先级。组件页按用途分组，点开一项即可边调边看预览。底栏样式可在「关于 → 界面」里切换。
- **平板布局**　竖屏保留单栏。横屏窗口足够宽时，左侧预览，右侧编辑。缩小分屏窗口后可以继续调整当前组件。（#56）

<details>
<summary>查看首页、组件页和控制中心设置的实机截图</summary>

| 首页 | 组件 | 控制中心 |
| :---: | :---: | :---: |
| <img src="https://raw.githubusercontent.com/yixing233/HyperDuo/main/docs/images/1.8.0/home.png" width="230" alt="无 Wi-Fi 场景下的圆环预览和组件排序"> | <img src="https://raw.githubusercontent.com/yixing233/HyperDuo/main/docs/images/1.8.0/components.png" width="230" alt="整体外观、信号与网络、电池与充电分组"> | <img src="https://raw.githubusercontent.com/yixing233/HyperDuo/main/docs/images/1.8.0/shade-settings.png" width="230" alt="控制中心使用原生电池，上行显示充电功率，下行显示电池温度"> |

首页大图是「无 Wi-Fi」场景预览，顶部状态栏显示手机的实时数据。

</details>

---

**安装**　从 1.7.4 或同签名的 1.7.5 测试版覆盖安装可保留设置。升级后请重启系统界面，让状态栏加载新版。
