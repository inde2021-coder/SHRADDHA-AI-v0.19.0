"""P-256 ECDH, HKDF-SHA256 and AES-256-GCM for Shraddha paired devices.

Both endpoints must compare the displayed short fingerprint out-of-band and
confirm it before using a derived key. The relay only forwards public keys and
opaque ciphertext envelopes.
"""
import base64
import hashlib
import re
import os
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF


class DeviceE2ECrypto:
    def __init__(self):
        self._private = ec.generate_private_key(ec.SECP256R1())
        self._public_der = self._private.public_key().public_bytes(
            serialization.Encoding.DER,
            serialization.PublicFormat.SubjectPublicKeyInfo,
        )

    @property
    def public_key_base64(self):
        return base64.b64encode(self._public_der).decode("ascii")

    def derive_peer_key(self, peer_public_key_base64, session_id, local_device_id, peer_device_id):
        if not isinstance(session_id, str) or not re.fullmatch(r"[A-Za-z0-9_-]{16,64}", session_id):
            raise ValueError("Invalid E2E session binding")
        if (not isinstance(local_device_id, str) or not re.fullmatch(r"[a-f0-9]{24}", local_device_id) or
                not isinstance(peer_device_id, str) or not re.fullmatch(r"[a-f0-9]{24}", peer_device_id) or
                local_device_id == peer_device_id):
            raise ValueError("Invalid canonical E2E peer identity")
        if not isinstance(peer_public_key_base64, str) or not 108 <= len(peer_public_key_base64) <= 344:
            raise ValueError("Invalid ECDH public key encoding size")
        peer_der = base64.b64decode(peer_public_key_base64, validate=True)
        if (not 80 <= len(peer_der) <= 256 or
                base64.b64encode(peer_der).decode("ascii") != peer_public_key_base64):
            raise ValueError("Invalid or non-canonical ECDH public key")
        peer_public = serialization.load_der_public_key(peer_der)
        if not isinstance(peer_public, ec.EllipticCurvePublicKey) or not isinstance(peer_public.curve, ec.SECP256R1):
            raise ValueError("Unsupported ECDH curve")
        shared = self._private.exchange(ec.ECDH(), peer_public)
        context = f"shraddha-device-e2e-v2|{session_id}|{'|'.join(sorted((local_device_id, peer_device_id)))}".encode("utf-8")
        salt = hashlib.sha256(context).digest()
        key = HKDF(algorithm=hashes.SHA256(), length=32, salt=salt, info=context).derive(shared)
        first, second = sorted((self._public_der, peer_der))
        fingerprint = hashlib.sha256(context + first + second).digest()[:16].hex().upper()
        fingerprint = "-".join(fingerprint[i:i + 4] for i in range(0, 16, 4))
        return key, fingerprint

    @staticmethod
    def encrypt(key, plaintext, associated_data):
        if (not isinstance(key, (bytes, bytearray)) or len(key) != 32 or
                not isinstance(plaintext, (bytes, bytearray)) or len(plaintext) > 2_500_000 or
                not isinstance(associated_data, (bytes, bytearray)) or len(associated_data) > 1_024):
            raise ValueError("Invalid E2E payload bounds")
        nonce = os.urandom(12)
        ciphertext = AESGCM(bytes(key)).encrypt(nonce, bytes(plaintext), bytes(associated_data))
        return {
            "nonce": base64.b64encode(nonce).decode("ascii").rstrip("="),
            "ciphertext": base64.b64encode(ciphertext).decode("ascii").rstrip("="),
        }

    @staticmethod
    def decrypt(key, nonce, ciphertext, associated_data):
        if (not isinstance(key, (bytes, bytearray)) or len(key) != 32 or
                not isinstance(associated_data, (bytes, bytearray)) or len(associated_data) > 1_024 or
                not isinstance(nonce, str) or len(nonce) != 16 or
                not isinstance(ciphertext, str) or not 22 <= len(ciphertext) <= 3_333_356):
            raise ValueError("Invalid or oversized E2E envelope")
        raw_nonce = base64.b64decode(nonce + ("=" * (-len(nonce) % 4)), validate=True)
        raw_ciphertext = base64.b64decode(ciphertext + ("=" * (-len(ciphertext) % 4)), validate=True)
        if (len(raw_nonce) != 12 or not 16 <= len(raw_ciphertext) <= 2_500_016 or
                base64.b64encode(raw_nonce).decode("ascii").rstrip("=") != nonce or
                base64.b64encode(raw_ciphertext).decode("ascii").rstrip("=") != ciphertext):
            raise ValueError("Invalid or non-canonical E2E envelope")
        return AESGCM(bytes(key)).decrypt(raw_nonce, raw_ciphertext, bytes(associated_data))
