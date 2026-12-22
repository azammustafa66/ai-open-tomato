"""The simulator signs webhooks exactly like the server verifies them (WebhookSignatureVerifier)."""

import hashlib
import hmac

from tomato_sim.signing import signature_header, signature_hex

# Same inputs and expected hex as WebhookSignatureVerifierTest.KNOWN_VECTOR_HEX on the Java side.
SECRET = "whsec_aiopen_r2_test"
T = 1_800_000_000
BODY = b'{"id":"evt_1","type":"payment.succeeded","data":{"order_id":"x","amount":10.00}}'
KNOWN_VECTOR_HEX = "addcbf3aa09565b46ad700e83a0f34be309fb728150121484d7bae545527c8b2"


def test_hex_matches_the_known_java_vector():
    assert signature_hex(SECRET, T, BODY) == KNOWN_VECTOR_HEX


def test_header_has_the_spec_format():
    assert signature_header(SECRET, T, BODY) == f"t={T},v1={KNOWN_VECTOR_HEX}"


def test_signs_the_raw_bytes_so_any_change_to_the_body_changes_the_signature():
    reformatted = BODY.replace(b"10.00", b"10.0")
    assert signature_hex(SECRET, T, reformatted) != KNOWN_VECTOR_HEX


def test_timestamp_is_part_of_the_signed_payload():
    expected = hmac.new(SECRET.encode(), f"{T + 1}.".encode() + BODY, hashlib.sha256).hexdigest()
    assert signature_hex(SECRET, T + 1, BODY) == expected
    assert expected != KNOWN_VECTOR_HEX
