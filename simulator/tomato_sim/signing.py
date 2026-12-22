"""Webhook signing, the same scheme the server verifies (SPEC.md, WebhookSignatureVerifier).

X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256(secret, "<t>." + raw body bytes)>
The raw bytes are signed and then sent unchanged, so JSON formatting can never break the signature.
"""

import hashlib
import hmac


def signature_hex(secret: str, unix_seconds: int, body: bytes) -> str:
    payload = f"{unix_seconds}.".encode("utf-8") + body
    return hmac.new(secret.encode("utf-8"), payload, hashlib.sha256).hexdigest()


def signature_header(secret: str, unix_seconds: int, body: bytes) -> str:
    return f"t={unix_seconds},v1={signature_hex(secret, unix_seconds, body)}"
