### 本次更新内容（v1.0.8.3）

- **新增 GitHub 账本双向同步与导入**：
  - 支持在 **更多 → GitHub 同步** 中绑定私有或公开 GitHub 仓库（支持 `owner/repo`、HTTPS/SSH 地址、自定义分支与子目录）。
  - 支持在 **更多 → 账本管理** 与 **首次添加账本** 中直接 **从 GitHub 导入** 仓库并自动绑定同步。
  - 基于 Git Blob SHA-1 三方比对：远端多文件拉取走同一原子事务与 Beancount 校验；本地修改自动合并为单个原子 Git Commit 推送，支持并发推送 422 自动变基重试。
  - 冲突零静默覆盖：保留 `.conflict-*` 副本并支持弹窗查看文本差异，可选择保留本机版本或采用 GitHub 版本。
  - 默认跳过 `.github/`、`scripts/`、`tests/`、`reports/` 等非账本目录，推送时完整保留仓库原有 CI 与辅助脚本。
  - 个人访问令牌（PAT）通过 Android Keystore AES-GCM 加密保存，不随账本导出、备份或写入日志。
