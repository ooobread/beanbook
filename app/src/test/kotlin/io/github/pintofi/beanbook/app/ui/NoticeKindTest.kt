package io.github.pintofi.beanbook.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class NoticeKindTest {
    @Test
    fun refusals_are_errors() {
        listOf(
            "Not saved: it would add 1 error to your ledger. Your ledger is unchanged.",
            "Could not read that file.",
            "Not imported. The file is too large.",
            "Backup failed: no space left.",
            "fava-portfolio-returns 2.8.0 did not load (No module named 'scipy'), so 2.7.0 is back in use.",
            "That file could not be read.",
            "Nothing changed: the download failed.",
            "Nothing was installed: no space left.",
            "Could not start: another install is running. Try again when it ends.",
        ).forEach { assertEquals(it, NoticeKind.ERROR, noticeKindOf(it)) }
    }

    @Test
    fun finished_work_is_a_success() {
        listOf("Imported 5 files.", "Saved.", "Moved to the trash. Nothing was deleted from any export you made.")
            .forEach { assertEquals(it, NoticeKind.SUCCESS, noticeKindOf(it)) }
    }

    @Test
    fun anything_else_is_information() {
        listOf("Nothing was imported yet.", "Sharing. Stops when you tap Stop sharing.", "Taken 2026-11-15.")
            .forEach { assertEquals(it, NoticeKind.INFO, noticeKindOf(it)) }
    }

    @Test
    fun chinese_notices_classify_the_same_way() {
        listOf("未保存：这会给账本新增 1 条错误。", "无法读取该文件。", "备份失败：存储空间不足。")
            .forEach { assertEquals(it, NoticeKind.ERROR, noticeKindOf(it)) }
        listOf("已导入 5 个文件。", "已保存。", "已移至回收站。")
            .forEach { assertEquals(it, NoticeKind.SUCCESS, noticeKindOf(it)) }
        listOf("尚未导入任何文件。", "正在共享。点按“停止共享”即可结束。")
            .forEach { assertEquals(it, NoticeKind.INFO, noticeKindOf(it)) }
    }
}
