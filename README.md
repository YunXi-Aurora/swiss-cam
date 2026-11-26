# SwissCam（占位名）

「瑞士军刀」相机 App —— 小巧体积、丰富功能：**AGC 生态资源迁移 · 本地 AI 图片超分 · 滤镜/水印/工具集**。

**状态**：M0 技术验证阶段（仓库引导完成，CI 已可成功构建探针 APK；相机栈待真机验证）。

## 本仓库当前内容

- `probe/` —— M0 相机栈探针 App（Camera2 能力报告 / 手动控制 / CameraX Interop），由 CI 构建为 debug APK 供真机验证。
- `.github/workflows/android-ci.yml` —— 构建 + 体积报告 + artifact 上传。

> 主应用模块（`app/`）将在 M1 引入；架构与里程碑见项目文档（当前在开发工作区维护，随后合入 `docs/`）。

## 构建

- 本地：Android Studio 打开本仓库，或 `gradle :probe:assembleDebug`
- CI：GitHub Actions `android-ci`（artifact：`swisscam-probe-debug`）

## 探针使用

见 `probe/` 模块对应验证清单（能力报告 → 手动控制 → Interop 三步）。

## 许可

TBD（建议 Apache-2.0，待定）。