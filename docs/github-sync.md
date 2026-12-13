# GitHub 同步与导入

Beanbook 支持直接与 GitHub 仓库进行双向账本同步，或直接从 GitHub 仓库克隆导入账本，无需在手机上安装额外 Git 客户端。

## 功能特性

- **从 GitHub 导入**：在 **更多 → 账本管理** 或 **添加账本** 页面点击 **从 GitHub 导入**，输入仓库地址（如 `ooobread/beancount-ledger`）和个人访问令牌（PAT），即可扫描分支与主入口文件并一键导入。
- **双向三方同步**：基于 Git Blob SHA-1 与 GitHub REST API（Git Data API），远端未变更时几乎零流量；多文件更新通过同一原子事务写入并经 Beancount 校验；本地修改打包为单次原子 Git Commit 推送（强制 non-fast-forward，永不强推）。
- **混合仓库保护**：仅同步 Beancount 账本文件（`.bean` / `.beancount`）、`documents/`、`prices/`、`files/` 以及主文件中 `option "documents"` 声明的目录；仓库中的 `.github/`、`scripts/`、`tests/`、`reports/` 等文件不会被写入手机，也不会在推送时被覆盖或删除。
- **冲突不覆盖**：双方同时修改同一文件时，远端版本将另存为 `<文件名>.conflict-<时间戳>`，支持行内文本差异对比，由你决定保留本机或采用 GitHub 版本。
- **安全存储**：PAT 使用 Android Keystore（AES-GCM）加密存储于应用私有目录，绝不写入账本、备份、镜像或日志。
