# 短剧播放器 1.1.4 图标

手机和安卓平板共用一套矢量资源。下表中的文件名均相对于 `app/src/main/res/`。

| 位置 | 文件 | 说明 |
| --- | --- | --- |
| 桌面和首页标题 | `drawable/ic_launcher_background.xml`、`drawable/ic_launcher_foreground.xml` | 暖红渐变底，折叠胶片围成播放键。两层画布均为 108 × 108，标题显示中心 72 × 72 部分。 |
| 安卓自适应图标 | `mipmap-anydpi-v26/ic_launcher.xml`、`mipmap-anydpi-v33/ic_launcher.xml` | 在支持主题图标的桌面上提供单色轮廓。 |
| 播放通知 | `drawable/media3_notification_small_icon.xml` | 保留三个胶片孔和中心镂空。 |
| 手机底栏、平板侧栏 | `drawable/nav_*.xml` | 推荐用星光播放卡，排行榜用奖杯，新剧用场记板，搜索用放大镜，我的用头像。选中态的文件名以 `_selected` 结尾。 |

入口、文字和顺序沿用 `Router.kt` 中的 Tab 枚举。两种布局都由 `App.kt` 绑定矢量图，跟随应用的深浅色切换。

## 图标创作说明

使用内置 image_gen 生成胶片折叠造型的概念稿。最终安装包直接使用 Android 矢量路径和渐变，导航图形也以矢量路径绘制。以下是概念稿的完整提示词，生成时启用了透明背景。

```text
Use case: logo-brand
Asset type: A single original die-cut white brand emblem, the isolated foreground layer of an Android app icon for a short-drama video player. It will sit on a vivid cherry-red background supplied by the app. Create just the emblem on fully transparent alpha.
Design one charismatic, immediately legible mark: a single broad ribbon of ivory-white cinema film, elegantly folded around itself to form a chunky, right-facing triangular PLAY loop, with a clean open triangular hole of transparent negative space at the center. Three generously sized, equally spaced round-corner rectangular sprocket holes cut through one straight segment of the film only, giving the silhouette a distinctive cinematic detail. A graceful short folded tail tucks under at the lower left. Optically balanced, precise rounded corners, slightly dimensional, premium Japanese paper-fold logo craft. The three broad planes are mainly bright snow white with one soft warm pearl blush fold and a small apricot-orange accent on its underside. Use restrained, silky, very subtle gradient shading only where the film folds. Strikingly simple, readable even at 32px. Square canvas. Large, centered, front view with a little transparent margin all around.
The empty center, perforations and all surrounding areas must be genuinely transparent. No background, no red tile, no outline, no colored enclosing shape, no extra play symbol, no lettering, no detached stars, no film reel, no device, no mockup, no shadow on the transparent ground, no watermark.
```
