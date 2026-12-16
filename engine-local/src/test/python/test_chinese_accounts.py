"""Chinese (Han) sub-account names load, inspect and validate without weakening official checks."""

import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "main" / "python"))

import ledger  # noqa: E402
import writer  # noqa: E402

VALID_LEDGER = """
option "title" "个人复式记账总账本 (Wei Android)"
option "operating_currency" "CNY"

2026-01-01 open Assets:专项资金:个人养老金 CNY
2026-01-01 open Liabilities:信用卡:中国银行4627 CNY
2026-01-01 open Expenses:饮食:外卖 CNY
2026-01-01 open Equity:期初余额 CNY

2026-01-02 * "存入"
  Assets:专项资金:个人养老金  1000.00 CNY
  Equity:期初余额

2026-01-03 * "美团外卖" "午餐"
  Liabilities:信用卡:中国银行4627  -32.50 CNY
  Expenses:饮食:外卖

2026-01-04 balance Assets:专项资金:个人养老金  1000.00 CNY
"""


class ChineseAccountsTests(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.root = Path(self.dir.name)

    def tearDown(self):
        self.dir.cleanup()

    def _write(self, name: str, content: str) -> Path:
        path = self.root / name
        path.write_text(content, encoding="utf-8")
        return path

    def test_chinese_subaccounts_inspect_and_validate_cleanly(self):
        path = self._write("wei-android.bean", VALID_LEDGER)

        validation = json.loads(writer.validate(str(path)))
        self.assertTrue(validation["ok"], validation)
        self.assertEqual(validation["errors"], [])

        payload = json.loads(ledger.inspect(str(path)))
        self.assertEqual(payload["errors"], [])
        accounts = {row["name"]: row for row in payload["accounts"]}
        self.assertIn("Assets:专项资金:个人养老金", accounts)
        self.assertIn("Expenses:饮食:外卖", accounts)
        self.assertEqual(
            accounts["Expenses:饮食:外卖"]["positions"],
            [{"number": "32.50", "currency": "CNY"}],
        )

    def test_lowercase_ascii_and_balance_failures_are_still_rejected(self):
        bad_ascii = self._write(
            "bad-ascii.bean",
            "2026-01-01 open Assets:lowercase CNY\n",
        )
        ascii_check = json.loads(writer.validate(str(bad_ascii)))
        self.assertTrue(ascii_check["ok"])
        self.assertTrue(
            any("invalid" in err["message"].lower() for err in ascii_check["errors"]),
            ascii_check,
        )

        bad_non_ascii = self._write(
            "bad-non-ascii.bean",
            "2026-01-01 open Assets:ärzte CNY\n",
        )
        non_ascii_check = json.loads(writer.validate(str(bad_non_ascii)))
        self.assertTrue(non_ascii_check["ok"])
        self.assertTrue(
            any("invalid account name" in err["message"].lower() for err in non_ascii_check["errors"]),
            non_ascii_check,
        )

        bad_balance = self._write(
            "bad-balance.bean",
            VALID_LEDGER + "\n2026-01-05 balance Assets:专项资金:个人养老金  999.00 CNY\n",
        )
        balance_check = json.loads(writer.validate(str(bad_balance)))
        self.assertTrue(balance_check["ok"])
        self.assertTrue(
            any("balance failed" in err["message"].lower() for err in balance_check["errors"]),
            balance_check,
        )

    def test_check_source_accepts_chinese_subaccounts_and_reports_syntax_errors(self):
        main_file = self._write("main.bean", VALID_LEDGER)
        good_fragment = self._write(
            "good.bean",
            '2026-01-05 * "早餐" "豆浆"\n  Expenses:饮食:外卖  5.00 CNY\n  Assets:专项资金:个人养老金\n',
        )
        good_out = self.root / "good.json"
        self.assertEqual(
            writer.check_source(str(good_fragment), "good.bean", str(main_file), str(good_out)),
            "ok",
        )
        self.assertEqual(json.loads(good_out.read_text(encoding="utf-8")), [])

        bad_fragment = self._write(
            "bad.bean",
            '2026-01-05 * "早餐"\n  Expenses:饮食:外卖  5.00 CNY\n  unclosed\n',
        )
        bad_out = self.root / "bad.json"
        self.assertEqual(
            writer.check_source(str(bad_fragment), "bad.bean", str(main_file), str(bad_out)),
            "ok",
        )
        errors = json.loads(bad_out.read_text(encoding="utf-8"))
        self.assertTrue(any(err["line"] == 3 for err in errors), errors)


if __name__ == "__main__":
    unittest.main()
