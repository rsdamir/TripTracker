"""Tests for the hardening work: photo upload validation/caps, host-header
guard, GPX coordinate/cap robustness, and report auto-hide threshold.

Reuses the `client` and `make_auth_headers` fixtures from conftest.py.
"""
import io

import pytest
from PIL import Image

from app import gpx_utils


def _img_bytes(fmt: str) -> bytes:
    im = Image.new("RGB", (6, 6), (120, 40, 200))
    buf = io.BytesIO()
    im.save(buf, fmt)
    return buf.getvalue()


MINI_GPX = b"""<?xml version="1.0"?>
<gpx version="1.1" creator="test">
  <trk><name>T</name><trkseg>
    <trkpt lat="35.7219" lon="51.3347"><ele>1200</ele><time>2024-01-01T10:00:00Z</time></trkpt>
    <trkpt lat="35.7225" lon="51.3355"><ele>1300</ele><time>2024-01-01T10:01:00Z</time></trkpt>
  </trkseg></trk>
</gpx>"""


async def _make_trail(client, make_auth_headers, gpx: bytes = MINI_GPX):
    headers = await make_auth_headers()
    files = {"gpx": ("t.gpx", gpx, "application/gpx+xml")}
    data = {"title": "Hi", "activity": "hiking", "difficulty": "moderate", "visibility": "public"}
    resp = await client.post("/trails", headers=headers, files=files, data=data)
    assert resp.status_code == 200, resp.text
    return resp.json()["id"], headers


class TestPhotoUploadHardening:
    async def _upload(self, client, trail_id, headers, data, name="p.png"):
        files = {"photo": (name, data, "image/png")}
        return await client.post(f"/trails/{trail_id}/photos", headers=headers, files=files)

    async def test_valid_png_accepted(self, client, make_auth_headers):
        tid, h = await _make_trail(client, make_auth_headers)
        r = await self._upload(client, tid, h, _img_bytes("PNG"))
        assert r.status_code == 200, r.text
        assert "/files/photos/" in r.json()["url"]

    async def test_valid_jpeg_accepted(self, client, make_auth_headers):
        tid, h = await _make_trail(client, make_auth_headers)
        r = await self._upload(client, tid, h, _img_bytes("JPEG"), "p.jpg")
        assert r.status_code == 200, r.text
        assert r.json()["url"].endswith(".jpg")

    async def test_text_renamed_png_rejected(self, client, make_auth_headers):
        tid, h = await _make_trail(client, make_auth_headers)
        r = await self._upload(client, tid, h, b"<html>not an image</html>", "p.png")
        assert r.status_code == 400

    async def test_truncated_png_rejected(self, client, make_auth_headers):
        tid, h = await _make_trail(client, make_auth_headers)
        broken = _img_bytes("PNG")[:20]  # truncate after header
        r = await self._upload(client, tid, h, broken, "p.png")
        assert r.status_code == 400

    async def test_per_trail_cap(self, client, make_auth_headers, monkeypatch):
        from app import config

        monkeypatch.setattr(config, "MAX_PHOTOS_PER_TRAIL", 2)
        tid, h = await _make_trail(client, make_auth_headers)
        assert (await self._upload(client, tid, h, _img_bytes("PNG"))).status_code == 200
        assert (await self._upload(client, tid, h, _img_bytes("PNG"))).status_code == 200
        r = await self._upload(client, tid, h, _img_bytes("PNG"))
        assert r.status_code == 413


class TestHostHeaderGuard:
    async def test_spoofed_host_not_leaked(self, client, make_auth_headers):
        tid, h = await _make_trail(client, make_auth_headers)
        ok = await client.post(
            f"/trails/{tid}/photos", headers=h, files={"photo": ("p.png", _img_bytes("PNG"), "image/png")}
        )
        assert ok.status_code == 200
        resp = await client.get(f"/trails/{tid}", headers={"X-Forwarded-Host": "evil.example.com"})
        assert resp.status_code == 200
        url = resp.json()["photos"][0]["url"]
        assert "evil.example.com" not in url
        # non-allowlisted host falls back to the (loopback) client host
        assert "127.0.0.1" in url or "localhost" in url


class TestGpxRobustness:
    def test_nonfinite_and_out_of_range_coords_skipped(self):
        gpx = (
            b'<gpx version="1.1"><trk><trkseg>'
            b'<trkpt lat="nan" lon="5"/><trkpt lat="inf" lon="5"/>'
            b'<trkpt lat="35.0" lon="51.0"/>'
            b'<trkpt lat="200" lon="0"/>'  # out of range → skipped
            b'</trkseg></trk></gpx>'
        )
        p = gpx_utils.parse_gpx(gpx)
        assert len(p.points) == 1
        assert p.points[0].lat == 35.0

    def test_valid_small_gpx_parses_stats(self):
        p = gpx_utils.parse_gpx(MINI_GPX)
        assert len(p.points) == 2
        assert p.points[0].lat == 35.7219
        assert p.distance_m > 0

    def test_point_cap(self, monkeypatch):
        monkeypatch.setattr(gpx_utils, "MAX_POINTS", 50)
        trkpts = b"".join(
            b'<trkpt lat="35.70" lon="51.33"/>' for _ in range(120)
        )
        gpx = b'<gpx version="1.1"><trk><trkseg>' + trkpts + b"</trkseg></trk></gpx>"
        p = gpx_utils.parse_gpx(gpx)
        assert 0 < len(p.points) <= 50


class TestReportAutoHide:
    async def test_auto_hides_after_five_reports(self, client, make_auth_headers):
        tid, _ = await _make_trail(client, make_auth_headers)
        for i in range(5):
            h = await make_auth_headers(f"reporter{i}", "pass12345")
            r = await client.post(
                f"/trails/{tid}/report", headers=h,
                json={"reason": "spam", "details": "x"},
            )
            assert r.status_code == 200
        # hidden trails become 404 (and their GPX too), and vanish from the list
        assert (await client.get(f"/trails/{tid}")).status_code == 404
        assert (await client.get(f"/trails/{tid}/gpx")).status_code == 404
        lst = (await client.get("/trails")).json()["items"]
        assert all(t["id"] != tid for t in lst)