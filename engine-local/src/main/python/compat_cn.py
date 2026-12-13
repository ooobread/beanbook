"""Enable Chinese (Han) account component starts for Beancount 3.2.3.

Upstream Beancount's C lexer already reads non-ASCII characters in account
names, while Python's account-name regex (`ACC_COMP_NAME_RE`) restricts the
first character of each sub-account to `\\p{Lu}` or `\\p{Nd}`. Because Han
characters belong to Unicode category `Lo` (caseless), sub-accounts starting
with Chinese characters such as `Assets:专项资金:个人养老金` fail validation
unless `\\p{Han}` is permitted at component starts.

This helper applies a minimal, idempotent in-process extension before Beancount
or Fava loads a ledger, without modifying any packaged wheel or weakening root
checks, lowercase rejection, balance assertions, or booking rules.
"""

from __future__ import annotations

_ENABLED = False


def enable_chinese_accounts() -> None:
    """Allow Han characters at sub-account component starts (idempotent)."""
    global _ENABLED
    if _ENABLED:
        return
    from beancount.core import account

    account.ACC_COMP_NAME_RE = r"[\p{Lu}\p{Han}\p{Nd}][\p{L}\p{Nd}\-]*"
    account.ACCOUNT_RE = r"(?:{})(?:{}{})+".format(
        account.ACC_COMP_TYPE_RE,
        account.sep,
        account.ACC_COMP_NAME_RE,
    )
    _ENABLED = True
