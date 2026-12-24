[release-notes-v131.md](https://github.com/user-attachments/files/36790844/release-notes-v131.md)
# 对比滑块 v1.3.1

原生 Android 图片对比小工具：两张图放一起，拖分割线看差异，双指缩放看细节。纯平台 API（Java + 自定义 View），无第三方依赖，APK 仅约 75 KB，无网络权限。Android 7.0+。

## 功能
- 滑块模式：拖动分割线对比，左右 / 上下方向底部栏一键切换
- 切换模式：按住右下角「对比」瞬间看右图，松开回左图
- 双指缩放 1x–20x、单指平移、双击复位，两图联动严格对齐
- 两图各自等比完整显示、绝不裁切（不同比例也不切边）
- 保存当前对比画面为高清 JPG 到相册
- 深色模式、横竖屏不丢状态

## 安装
下载下方 `ImageComparisonSlider131.apk` 直接安装。

## 源码
仓库源码不含签名密钥；自建 release 版请在根目录放本地 `keystore.properties` 指向自己的密钥库，无此文件可直接编 debug 版。
