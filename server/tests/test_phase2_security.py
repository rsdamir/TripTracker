"""Phase 2: authenticated/deduped reports, central visibility + moderation."""
import io

from PIL import Image

MINI_GPX = b"""<?xml version="1.0"?>
<gpx version="1.1" creator="test"><trk><name>T</name><trkseg>
<trkpt lat="35.7219" lon="51.3347"/><trkpt lat="35.7225" lon="51.3355"/>
</trkseg></trk></gpx>"""


def _png() -> bytes:
    buf = io.BytesIO()
    Image.new("RGB", (6, 6), (10, 20, 30)).save(buf, "PNG")
    return buf.getvalue()


async def _trail(client, make_auth_headers, visibility="public", username="owner"):
    h = await make_auth_headers(username, "pass12345")
    r = await client.post(
        "/trails", headers=h,
        files={"gpx": ("t.gpx", MINI_GPX, "application/gpx+xml")},
        data={"title": "T", "activity": "hiking", "difficulty": "easy",
              "visibility": visibility},
    )
    assert r.status_code == 200, r.text
    return r.json()["id"], h


class TestReports:
    async def test_anonymous_report_rejected(self, client, make_auth_headers):
        tid, _ = await _trail(client, make_auth_headers)
        r = await client.post(f"/trails/{tid}/report", json={"reason": "spam"})
        assert r.status_code == 401

    async def test_duplicate_report_deduped_and_never_hides(
        self, client, make_auth_headers
    ):
        tid, _ = await _trail(client, make_auth_headers)
        h = await make_auth_headers("reporter", "pass12345")
        first = None
        for _ in range(6):
            r = await client.post(
                f"/trails/{tid}/report", headers=h, json={"reason": "spam"}
            )
            assert r.status_code == 200
            if first is None:
                first = r.json()
                assert first["duplicate"] is False
            else:
                assert r.json()["duplicate"] is True
                assert r.json()["report_id"] == first["report_id"]
                assert r.json()["open_reports"] == 1
        assert (await client.get(f"/trails/{tid}")).status_code == 200

    async def test_report_rate_limited(self, client, make_auth_headers, monkeypatch):
        from app import config

        monkeypatch.setattr(config, "RATE_REPORT_USER_PER_MIN", 2)
        tid, _ = await _trail(client, make_auth_headers)
        h = await make_auth_headers("reporter", "pass12345")
        for _ in range(2):
            r = await client.post(
                f"/trails/{tid}/report", headers=h, json={"reason": "spam"}
            )
            assert r.status_code == 200
        r = await client.post(
            f"/trails/{tid}/report", headers=h, json={"reason": "spam"}
        )
        assert r.status_code == 429


class TestVisibilityModeration:
    async def test_private_trail_surfaces_closed_to_others(
        self, client, make_auth_headers
    ):
        tid, owner = await _trail(client, make_auth_headers, visibility="private")
        other = await make_auth_headers("other", "pass12345")
        up = await client.post(
            f"/trails/{tid}/photos", headers=owner,
            files={"photo": ("p.png", _png(), "image/png")},
        )
        assert up.status_code == 200, up.text
        photo_url = up.json()["url"]
        photo_path = "/files/photos/" + photo_url.rsplit("/", 1)[-1]

        for headers in (None, other):
            kw = {"headers": headers} if headers else {}
            assert (await client.get(f"/trails/{tid}", **kw)).status_code == 404
            assert (await client.get(f"/trails/{tid}/gpx", **kw)).status_code == 404
            assert (await client.get(f"/trails/{tid}/comments", **kw)).status_code == 404
            assert (await client.get(photo_path, **kw)).status_code == 404
        assert (await client.post(f"/trails/{tid}/like", headers=other)).status_code == 404
        r = await client.post(
            f"/trails/{tid}/comments", headers=other, json={"body": "hi"}
        )
        assert r.status_code == 404
        # Owner still sees everything, including the photo.
        assert (await client.get(photo_path, headers=owner)).status_code == 200
        assert (await client.get(f"/trails/{tid}/comments", headers=owner)).status_code == 200

    async def test_author_cannot_undo_moderation_hide(
        self, client, make_auth_headers, admin_headers
    ):
        tid, owner = await _trail(client, make_auth_headers)
        up = await client.post(
            f"/trails/{tid}/photos", headers=owner,
            files={"photo": ("p.png", _png(), "image/png")},
        )
        photo_path = "/files/photos/" + up.json()["url"].rsplit("/", 1)[-1]
        r = await client.post(
            f"/admin/trails/{tid}/visibility", headers=admin_headers,
            json={"visibility": "hidden"},
        )
        assert r.status_code == 200
        assert r.json()["moderation_state"] == "hidden"
        # Author flipping visibility must not resurrect the trail.
        r = await client.patch(
            f"/trails/{tid}", headers=owner, json={"visibility": "public"}
        )
        assert r.status_code == 200
        assert r.json()["moderation_state"] == "hidden"
        assert (await client.get(f"/trails/{tid}", headers=owner)).status_code == 404
        assert (await client.get(photo_path, headers=owner)).status_code == 404
        assert (await client.get(f"/trails/{tid}/comments", headers=owner)).status_code == 404
        lst = (await client.get("/trails", headers=owner)).json()["items"]
        assert all(t["id"] != tid for t in lst)
        # Admin can restore it.
        r = await client.post(
            f"/admin/trails/{tid}/visibility", headers=admin_headers,
            json={"visibility": "public"},
        )
        assert r.json()["moderation_state"] == "visible"
        assert (await client.get(f"/trails/{tid}")).status_code == 200


class TestUploadAndProxyCaps:
    async def test_oversized_gpx_rejected(self, client, make_auth_headers, monkeypatch):
        from app import config

        monkeypatch.setattr(config, "MAX_GPX_BYTES", 100)
        h = await make_auth_headers("owner", "pass12345")
        r = await client.post(
            "/trails", headers=h,
            files={"gpx": ("t.gpx", MINI_GPX, "application/gpx+xml")},
            data={"title": "T", "activity": "hiking", "difficulty": "easy",
                  "visibility": "public"},
        )
        assert r.status_code == 413

    async def test_oversized_photo_rejected(self, client, make_auth_headers, monkeypatch):
        from app import config

        tid, h = await _trail(client, make_auth_headers)
        monkeypatch.setattr(config, "MAX_PHOTO_BYTES", 10)
        r = await client.post(
            f"/trails/{tid}/photos", headers=h,
            files={"photo": ("p.png", _png(), "image/png")},
        )
        assert r.status_code == 413

    async def test_tile_proxy_caps_and_validates(self, client, monkeypatch):
        from app import main

        png = b"\x89PNG\r\n\x1a\n" + b"x" * 200
        monkeypatch.setattr(main, "_fetch_capped", lambda url, headers, cap: (200, png))
        r = await client.get("/tile/OSMStandard/10/1/2")
        assert r.status_code == 200
        assert r.content == png
        # Non-image upstream payload is not cached/served.
        monkeypatch.setattr(
            main, "_fetch_capped", lambda url, headers, cap: (200, b"<html>" + b"x" * 200)
        )
        r = await client.get("/tile/OSMStandard/10/3/4")
        assert r.status_code == 502

    async def test_tile_proxy_rate_limited(self, client, monkeypatch):
        from app import config, main

        monkeypatch.setattr(config, "RATE_PROXY_IP_PER_MIN", 1)
        png = b"\x89PNG\r\n\x1a\n" + b"x" * 200
        monkeypatch.setattr(main, "_fetch_capped", lambda url, headers, cap: (200, png))
        assert (await client.get("/tile/OSMStandard/11/1/2")).status_code == 200
        assert (await client.get("/tile/OSMStandard/11/1/3")).status_code == 429

    def test_cache_write_prunes_oldest_over_cap(self, tmp_path):
        from app.main import _cache_write_capped

        old = tmp_path / "old.bin"
        old.write_bytes(b"o" * 100)
        import os, time

        past = time.time() - 1000
        os.utime(old, (past, past))
        new = tmp_path / "sub" / "new.bin"
        _cache_write_capped(tmp_path, new, b"n" * 100, cap=150)
        assert new.exists()
        assert not old.exists()
