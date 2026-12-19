import threading
from functools import partial
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from uuid import uuid4

import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.main import create_app, validate_production_settings


class _MockStorageHandler(BaseHTTPRequestHandler):
    def do_GET(self):  # noqa: N802
        state = self.server.state  # type: ignore[attr-defined]
        path = self.path.split("?", 1)[0]
        if "redirect" in self.path:
            self.send_response(302)
            self.send_header("Location", "https://evil.example/steal.csv")
            self.end_headers()
            return
        if "expired" in self.path:
            self.send_response(403)
            self.end_headers()
            self.wfile.write(b'{"error":"expired token"}')
            return
        payload = state["objects"].get(path)
        if payload is None:
            self.send_response(404)
            self.end_headers()
            self.wfile.write(b'{"error":"not_found"}')
            return
        self.send_response(200)
        self.send_header("Content-Type", "text/csv")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def do_PUT(self):  # noqa: N802
        state = self.server.state  # type: ignore[attr-defined]
        if "redirect" in self.path:
            self.send_response(307)
            self.send_header("Location", "https://evil.example/exfiltrate")
            self.end_headers()
            return
        if "expired" in self.path:
            self.send_response(401)
            self.end_headers()
            return
        length = int(self.headers.get("Content-Length", "0"))
        body = self.rfile.read(length)
        path = self.path.split("?", 1)[0]
        state["uploaded"][path] = {
            "body": body,
            "content_type": self.headers.get("Content-Type"),
            "authorization": self.headers.get("Authorization"),
            "apikey": self.headers.get("apikey"),
        }
        self.send_response(200)
        self.end_headers()
        self.wfile.write(b'{"Key":"insightflow-storage/uploaded.csv"}')

    def log_message(self, format, *args):  # noqa: A002
        return


def _start_mock_server():
    server = ThreadingHTTPServer(("127.0.0.1", 0), _MockStorageHandler)
    server.state = {"objects": {}, "uploaded": {}}  # type: ignore[attr-defined]
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    return server


def _url_mode_client(monkeypatch, *, max_file_size_mb: int = 5):
    from app.config import get_settings

    app = create_app()
    settings = Settings(
        internal_api_key="test-internal-key",
        storage_mode="url",
        storage_root=None,
        allowed_signed_url_hosts=("127.0.0.1",),
        allow_insecure_local_urls=True,
        max_file_size_mb=max_file_size_mb,
        max_rows=1000,
        max_columns=50,
    )
    app.dependency_overrides[get_settings] = lambda: settings
    return TestClient(app)


def test_url_mode_health_profile_eda_and_clean(monkeypatch):
    srv = _start_mock_server()
    try:
        port = srv.server_port
        ds_id = str(uuid4())
        read_path = f"/storage/v1/object/sign/insightflow-storage/uploads/1/{ds_id}/v0.csv"
        write_path = f"/storage/v1/object/upload/sign/insightflow-storage/uploads/1/{ds_id}/v1.csv"
        srv.state["objects"][read_path] = b"region,sales\n North ,100\n North ,100\nSouth,200\n"

        client = _url_mode_client(monkeypatch)
        headers = {"X-Internal-Key": "test-internal-key"}

        health = client.get("/internal/v1/health", headers=headers)
        assert health.status_code == 200
        assert health.json()["storageMode"] == "url"
        assert health.json()["storageRoot"] is None

        prof = client.post(
            f"/internal/v1/datasets/{ds_id}/profile",
            headers=headers,
            json={
                "user_id": 1,
                "dataset_version": 0,
                "stored_name": "v0.csv",
                "source_url": f"http://127.0.0.1:{port}{read_path}?token=secret-read-tok",
            },
        )
        assert prof.status_code == 200
        assert prof.json()["rowCount"] == 3

        clean = client.post(
            f"/internal/v1/datasets/{ds_id}/clean",
            headers=headers,
            json={
                "user_id": 1,
                "source_version": 0,
                "source_stored_name": "v0.csv",
                "target_version": 1,
                "target_stored_name": "v1.csv",
                "operation_id": str(uuid4()),
                "execution_budget_seconds": 27,
                "operations": [{"type": "trim_whitespace"}, {"type": "remove_duplicates"}],
                "source_url": f"http://127.0.0.1:{port}{read_path}?token=secret-read-tok",
                "target_upload_url": f"http://127.0.0.1:{port}{write_path}?token=secret-put-tok",
            },
        )
        assert clean.status_code == 200
        assert clean.json()["rowsAfter"] == 2
        uploaded = srv.state["uploaded"][write_path]
        assert uploaded["content_type"] == "text/csv"
        assert uploaded["authorization"] is None
        assert uploaded["apikey"] is None
        assert b"North,100" in uploaded["body"]
    finally:
        srv.shutdown()


def test_url_mode_rejects_ssrf_missing_expired_and_oversize(monkeypatch):
    srv = _start_mock_server()
    try:
        port = srv.server_port
        ds_id = str(uuid4())
        read_path = f"/storage/v1/object/sign/insightflow-storage/uploads/1/{ds_id}/v0.csv"
        srv.state["objects"][read_path] = b"a\n" + (b"1234567890\n" * 150000)

        client = _url_mode_client(monkeypatch, max_file_size_mb=1)
        headers = {"X-Internal-Key": "test-internal-key"}

        # Disallowed host (SSRF protection)
        ssrf = client.post(
            f"/internal/v1/datasets/{ds_id}/profile",
            headers=headers,
            json={
                "user_id": 1,
                "dataset_version": 0,
                "stored_name": "v0.csv",
                "source_url": "https://169.254.169.254/storage/v1/object/sign/b/k?token=x",
            },
        )
        assert ssrf.status_code == 403
        assert ssrf.json()["detail"]["code"] == "FORBIDDEN_STORAGE_HOST"

        # Disallowed path prefix
        bad_path = client.post(
            f"/internal/v1/datasets/{ds_id}/profile",
            headers=headers,
            json={
                "user_id": 1,
                "dataset_version": 0,
                "stored_name": "v0.csv",
                "source_url": f"http://127.0.0.1:{port}/admin/secret?token=x",
            },
        )
        assert bad_path.status_code == 400
        assert bad_path.json()["detail"]["code"] == "VALIDATION_ERROR"

        # Expired signed URL does not leak token in error payload
        expired = client.post(
            f"/internal/v1/datasets/{ds_id}/profile",
            headers=headers,
            json={
                "user_id": 1,
                "dataset_version": 0,
                "stored_name": "v0.csv",
                "source_url": f"http://127.0.0.1:{port}{read_path}?token=expired-secret-tok",
            },
        )
        assert expired.status_code == 502
        assert expired.json()["detail"]["code"] == "STORAGE_URL_EXPIRED"
        assert "expired-secret-tok" not in expired.text

        # Missing object -> 404
        missing = client.post(
            f"/internal/v1/datasets/{ds_id}/profile",
            headers=headers,
            json={
                "user_id": 1,
                "dataset_version": 0,
                "stored_name": "v0.csv",
                "source_url": f"http://127.0.0.1:{port}/storage/v1/object/sign/b/missing?token=ok",
            },
        )
        assert missing.status_code == 404
        assert missing.json()["detail"]["code"] == "STORAGE_OBJECT_NOT_FOUND"

        # File exceeding max_file_size_mb -> 413
        oversize = client.post(
            f"/internal/v1/datasets/{ds_id}/profile",
            headers=headers,
            json={
                "user_id": 1,
                "dataset_version": 0,
                "stored_name": "v0.csv",
                "source_url": f"http://127.0.0.1:{port}{read_path}?token=ok",
            },
        )
        assert oversize.status_code == 413
        assert oversize.json()["detail"]["code"] == "FILE_TOO_LARGE"

        # 302 redirect on GET must NOT be followed
        redir_get = client.post(
            f"/internal/v1/datasets/{ds_id}/profile",
            headers=headers,
            json={
                "user_id": 1,
                "dataset_version": 0,
                "stored_name": "v0.csv",
                "source_url": f"http://127.0.0.1:{port}{read_path}?redirect=1",
            },
        )
        assert redir_get.status_code == 502
        assert redir_get.json()["detail"]["code"] == "STORAGE_REDIRECT_BLOCKED"

        # 307 redirect on PUT must NOT be followed
        write_path = f"/storage/v1/object/upload/sign/insightflow-storage/uploads/1/{ds_id}/v1.csv"
        srv.state["objects"][read_path] = b"region,sales\n North ,100\n"
        redir_put = client.post(
            f"/internal/v1/datasets/{ds_id}/clean",
            headers=headers,
            json={
                "user_id": 1,
                "source_version": 0,
                "source_stored_name": "v0.csv",
                "target_version": 1,
                "target_stored_name": "v1.csv",
                "operation_id": str(uuid4()),
                "execution_budget_seconds": 27,
                "operations": [{"type": "trim_whitespace"}],
                "source_url": f"http://127.0.0.1:{port}{read_path}?token=ok",
                "target_upload_url": f"http://127.0.0.1:{port}{write_path}?redirect=1",
            },
        )
        assert redir_put.status_code == 502
        assert redir_put.json()["detail"]["code"] == "STORAGE_REDIRECT_BLOCKED"
    finally:
        srv.shutdown()


def test_production_settings_fail_fast_on_default_secrets_and_missing_hosts():
    with pytest.raises(RuntimeError, match="INTERNAL_API_KEY"):
        validate_production_settings(
            Settings(
                env="production",
                internal_api_key="change-me-local-internal-key-min-32-chars",
                storage_mode="url",
                allowed_signed_url_hosts=("demo.supabase.co",),
            )
        )

    with pytest.raises(RuntimeError, match="ALLOWED_SIGNED_URL_HOSTS"):
        validate_production_settings(
            Settings(
                env="production",
                internal_api_key="a" * 32,
                storage_mode="url",
                allowed_signed_url_hosts=(),
            )
        )

    validate_production_settings(
        Settings(
            env="production",
            internal_api_key="a" * 32,
            storage_mode="url",
            allowed_signed_url_hosts=("demo.supabase.co",),
        )
    )
