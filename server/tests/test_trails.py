"""Tests for trails endpoints (list, create, get, like, comment, GPX download)."""
import pytest
from httpx import AsyncClient

GPX_SAMPLE = b"""<?xml version="1.0"?>
<gpx version="1.1" creator="test">
  <trk>
    <name>Test Trail</name>
    <trkseg>
      <trkpt lat="35.7219" lon="51.3347"><ele>1200</ele><time>2024-01-01T10:00:00Z</time></trkpt>
      <trkpt lat="35.7220" lon="51.3348"><ele>1210</ele><time>2024-01-01T10:00:10Z</time></trkpt>
      <trkpt lat="35.7221" lon="51.3349"><ele>1220</ele><time>2024-01-01T10:00:20Z</time></trkpt>
    </trkseg>
  </trk>
</gpx>"""


@pytest.fixture
async def client():
    """Async test client for the FastAPI app."""
    from app.main import app
    from httpx import ASGITransport
    async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as ac:
        yield ac


@pytest.fixture
async def make_auth_headers(client):
    """Factory to create auth headers for a given user."""
    async def _make(username: str = "testuser", password: str = "testpass123"):
        # Try to register (ignore if already exists)
        resp = await client.post("/auth/register", json={"username": username, "password": password, "display_name": username})
        if resp.status_code not in (200, 409):
            # Unexpected error
            resp.raise_for_status()
        # Now login
        resp = await client.post("/auth/login", json={"username": username, "password": password})
        assert resp.status_code == 200, f"Login failed: {resp.status_code} {resp.text}"
        token = resp.json()["token"]
        return {"Authorization": f"Bearer {token}"}
    return _make


@pytest.fixture
def sample_gpx():
    return GPX_SAMPLE


class TestAuth:
    """Authentication flow tests."""

    @pytest.mark.asyncio
    async def test_register_login_me(self, client, make_auth_headers):
        username = "newuser"
        password = "newpass123"
        resp = await client.post("/auth/register", json={
            "username": username,
            "password": password,
            "display_name": "New User"
        })
        assert resp.status_code == 200
        data = resp.json()
        assert "token" in data
        assert data["user"]["username"] == username

        # Login
        resp = await client.post("/auth/login", json={"username": username, "password": password})
        assert resp.status_code == 200
        token = resp.json()["token"]

        # /auth/me
        resp = await client.get("/auth/me", headers={"Authorization": f"Bearer {token}"})
        assert resp.status_code == 200
        assert resp.json()["username"] == username

    @pytest.mark.asyncio
    async def test_login_wrong_password(self, client, make_auth_headers):
        await client.post("/auth/register", json={"username": "u1", "password": "p1"})
        resp = await client.post("/auth/login", json={"username": "u1", "password": "wrong"})
        assert resp.status_code == 401

    @pytest.mark.asyncio
    async def test_duplicate_username(self, client, make_auth_headers):
        await client.post("/auth/register", json={"username": "dup", "password": "password123"})
        resp = await client.post("/auth/register", json={"username": "dup", "password": "password456"})
        assert resp.status_code == 409


class TestTrails:
    """Trail endpoint tests."""

    @pytest.mark.asyncio
    async def test_create_trail(self, client, make_auth_headers, sample_gpx):
        headers = await make_auth_headers()
        files = {"gpx": ("trail.gpx", sample_gpx, "application/gpx+xml")}
        data = {
            "title": "My Trail",
            "description": "A nice hike",
            "activity": "hiking",
            "difficulty": "moderate",
            "visibility": "public",
            "peak_name": "Test Peak"
        }
        resp = await client.post("/trails", headers=headers, files=files, data=data)
        assert resp.status_code == 200
        trail = resp.json()
        assert trail["title"] == "My Trail"
        assert trail["activity"] == "hiking"
        assert trail["difficulty"] == "moderate"
        assert trail["visibility"] == "public"
        assert trail["peak_name"] == "Test Peak"
        assert trail["author"]["username"] == "testuser"
        assert "id" in trail

    @pytest.mark.asyncio
    async def test_create_trail_invalid_activity(self, client, make_auth_headers, sample_gpx):
        headers = await make_auth_headers()
        files = {"gpx": ("trail.gpx", sample_gpx, "application/gpx+xml")}
        data = {"title": "T", "activity": "invalid", "difficulty": "easy", "visibility": "public"}
        resp = await client.post("/trails", headers=headers, files=files, data=data)
        assert resp.status_code == 400

    @pytest.mark.asyncio
    async def test_create_trail_invalid_gpx(self, client, make_auth_headers):
        headers = await make_auth_headers()
        files = {"gpx": ("bad.gpx", b"not gpx", "application/gpx+xml")}
        data = {"title": "T", "activity": "hiking", "difficulty": "easy", "visibility": "public"}
        resp = await client.post("/trails", headers=headers, files=files, data=data)
        assert resp.status_code == 400

    @pytest.mark.asyncio
    async def test_create_trail_unauthorized(self, client, sample_gpx):
        files = {"gpx": ("trail.gpx", sample_gpx, "application/gpx+xml")}
        data = {"title": "T", "activity": "hiking", "difficulty": "easy", "visibility": "public"}
        resp = await client.post("/trails", files=files, data=data)
        assert resp.status_code == 401

    @pytest.mark.asyncio
    async def test_list_trails_public(self, client, make_auth_headers, sample_gpx):
        headers = await make_auth_headers()
        # Create a few public trails
        for i in range(3):
            files = {"gpx": (f"t{i}.gpx", sample_gpx, "application/gpx+xml")}
            data = {"title": f"Trail {i}", "activity": "hiking", "difficulty": "easy", "visibility": "public"}
            await client.post("/trails", headers=headers, files=files, data=data)

        resp = await client.get("/trails")
        assert resp.status_code == 200
        data = resp.json()
        assert data["count"] >= 3
        assert len(data["items"]) >= 3

    @pytest.mark.asyncio
    async def test_list_trails_nearby(self, client, make_auth_headers, sample_gpx):
        headers = await make_auth_headers()
        files = {"gpx": ("nearby.gpx", sample_gpx, "application/gpx+xml")}
        data = {"title": "Nearby Trail", "activity": "hiking", "difficulty": "easy", "visibility": "public"}
        await client.post("/trails", headers=headers, files=files, data=data)

        resp = await client.get("/trails?lat=35.72&lon=51.33&radius_m=10000&sort=nearby")
        assert resp.status_code == 200
        items = resp.json()["items"]
        assert len(items) >= 1

    @pytest.mark.asyncio
    async def test_get_trail_detail(self, client, make_auth_headers, sample_gpx):
        headers = await make_auth_headers()
        files = {"gpx": ("detail.gpx", sample_gpx, "application/gpx+xml")}
        data = {"title": "Detail Trail", "activity": "hiking", "difficulty": "moderate", "visibility": "public"}
        create = await client.post("/trails", headers=headers, files=files, data=data)
        trail_id = create.json()["id"]

        resp = await client.get(f"/trails/{trail_id}")
        assert resp.status_code == 200
        trail = resp.json()
        assert trail["id"] == trail_id
        assert trail["title"] == "Detail Trail"
        assert "author" in trail
        assert "photos" in trail

    @pytest.mark.asyncio
    async def test_get_trail_not_found(self, client):
        resp = await client.get("/trails/nonexistent-id")
        assert resp.status_code == 404

    @pytest.mark.asyncio
    async def test_like_trail(self, client, make_auth_headers, sample_gpx):
        headers = await make_auth_headers()
        files = {"gpx": ("like.gpx", sample_gpx, "application/gpx+xml")}
        data = {"title": "Like Test", "activity": "hiking", "difficulty": "easy", "visibility": "public"}
        create = await client.post("/trails", headers=headers, files=files, data=data)
        trail_id = create.json()["id"]

        # Like
        resp = await client.post(f"/trails/{trail_id}/like", headers=await make_auth_headers())
        assert resp.status_code == 200
        result = resp.json()
        assert result["liked"] is True
        assert result["likes_count"] == 1

        # Unlike
        resp = await client.post(f"/trails/{trail_id}/like", headers=await make_auth_headers())
        assert resp.status_code == 200
        result = resp.json()
        assert result["liked"] is False
        assert result["likes_count"] == 0

    @pytest.mark.asyncio
    async def test_like_trail_unauthorized(self, client, make_auth_headers, sample_gpx):
        headers = await make_auth_headers()
        files = {"gpx": ("t.gpx", sample_gpx, "application/gpx+xml")}
        data = {"title": "T", "activity": "hiking", "difficulty": "easy", "visibility": "public"}
        create = await client.post("/trails", headers=headers, files=files, data=data)
        trail_id = create.json()["id"]

        resp = await client.post(f"/trails/{trail_id}/like")
        assert resp.status_code == 401

    @pytest.mark.asyncio
    async def test_comment_on_trail(self, client, make_auth_headers, sample_gpx):
        headers = await make_auth_headers()
        files = {"gpx": ("comment.gpx", sample_gpx, "application/gpx+xml")}
        data = {"title": "Comment Test", "activity": "hiking", "difficulty": "easy", "visibility": "public"}
        create = await client.post("/trails", headers=headers, files=files, data=data)
        trail_id = create.json()["id"]

        resp = await client.post(f"/trails/{trail_id}/comments", headers=await make_auth_headers(), json={"body": "Great trail!"})
        assert resp.status_code == 200
        comment = resp.json()
        assert comment["body"] == "Great trail!"
        assert comment["author"]["username"] == "testuser"

        # Get comments
        resp = await client.get(f"/trails/{trail_id}/comments")
        assert resp.status_code == 200
        comments = resp.json()
        assert len(comments) == 1

    @pytest.mark.asyncio
    async def test_download_gpx(self, client, make_auth_headers, sample_gpx):
        headers = await make_auth_headers()
        files = {"gpx": ("orig.gpx", sample_gpx, "application/gpx+xml")}
        data = {"title": "GPX Download", "activity": "hiking", "difficulty": "easy", "visibility": "public"}
        create = await client.post("/trails", headers=headers, files=files, data=data)
        trail_id = create.json()["id"]

        resp = await client.get(f"/trails/{trail_id}/gpx")
        assert resp.status_code == 200
        assert resp.headers["content-type"] == "application/gpx+xml"
        content = resp.content
        assert b"<gpx" in content

    @pytest.mark.asyncio
    async def test_report_trail(self, client, make_auth_headers, sample_gpx):
        headers = await make_auth_headers("owner", "pass123")
        files = {"gpx": ("t.gpx", sample_gpx, "application/gpx+xml")}
        data = {"title": "Report Test", "activity": "hiking", "difficulty": "easy", "visibility": "public"}
        create = await client.post("/trails", headers=headers, files=files, data=data)
        trail_id = create.json()["id"]

        # Anonymous reports are rejected (phase 2)
        resp = await client.post(f"/trails/{trail_id}/report", json={"reason": "spam", "details": "This is spam"})
        assert resp.status_code == 401
        reporter = await make_auth_headers("reporter", "pass789")
        resp = await client.post(
            f"/trails/{trail_id}/report", headers=reporter,
            json={"reason": "spam", "details": "This is spam"},
        )
        assert resp.status_code == 200
        json_data = resp.json()
        assert "report_id" in json_data or "message" in json_data
        if "message" in json_data:
            assert "submitted" in json_data["message"].lower()
        elif "report_id" in json_data:
            # successful report returns report_id + open_reports
            assert json_data["open_reports"] >= 0

    @pytest.mark.asyncio
    async def test_search_trails(self, client, make_auth_headers, sample_gpx):
        headers = await make_auth_headers()
        for title in ["Alborz Peak", "Damavand Summit", "Tochal Trail"]:
            files = {"gpx": (f"{title}.gpx", sample_gpx, "application/gpx+xml")}
            data = {"title": title, "activity": "hiking", "difficulty": "moderate", "visibility": "public"}
            await client.post("/trails", headers=headers, files=files, data=data)

        resp = await client.get("/trails?q=damavand")
        assert resp.status_code == 200
        items = resp.json()["items"]
        assert len(items) == 1
        assert "damavand" in items[0]["title"].lower()

    @pytest.mark.asyncio
    async def test_visibility_private_hidden(self, client, make_auth_headers, sample_gpx):
        headers1 = await make_auth_headers("owner", "pass123")
        files = {"gpx": ("t.gpx", sample_gpx, "application/gpx+xml")}

        # Private trail
        data = {"title": "Private", "activity": "hiking", "difficulty": "easy", "visibility": "private"}
        create = await client.post("/trails", headers=headers1, files=files, data=data)
        private_id = create.json()["id"]

        # Authors cannot create a moderation-hidden trail (phase 2)
        data["visibility"] = "hidden"
        data["title"] = "Hidden"
        create = await client.post("/trails", headers=headers1, files=files, data=data)
        assert create.status_code == 400
        hidden_id = private_id

        # Other user cannot see them in list
        headers2 = await make_auth_headers("other", "pass456")
        resp = await client.get("/trails", headers=headers2)
        titles = [t["title"] for t in resp.json()["items"]]
        assert "Private" not in titles
        assert "Hidden" not in titles

        # Owner can see private
        resp = await client.get("/trails", headers=headers1)
        titles = [t["title"] for t in resp.json()["items"]]
        assert "Private" in titles

        # Private trail is invisible to other users via direct link
        resp = await client.get(f"/trails/{hidden_id}", headers=headers2)
        assert resp.status_code == 404


class TestAdmin:
    """Admin endpoint tests."""

    @pytest.fixture
    def admin_token(self):
        from app.config import load_or_create_admin_token
        return load_or_create_admin_token()

    @pytest.mark.asyncio
    async def test_admin_reports(self, client, admin_token):
        headers = {"X-Admin-Token": admin_token}
        resp = await client.get("/admin/reports", headers=headers)
        assert resp.status_code == 200
        data = resp.json()
        assert isinstance(data, dict)
        assert "count" in data
        assert "items" in data
        assert isinstance(data["items"], list)

    @pytest.mark.asyncio
    async def test_admin_hide_trail(self, client, make_auth_headers, sample_gpx, admin_token):
        headers = await make_auth_headers()
        files = {"gpx": ("admin.gpx", sample_gpx, "application/gpx+xml")}
        data = {"title": "Admin Hide", "activity": "hiking", "difficulty": "easy", "visibility": "public"}
        create = await client.post("/trails", headers=headers, files=files, data=data)
        trail_id = create.json()["id"]

        admin_headers = {"X-Admin-Token": admin_token}
        resp = await client.post(f"/admin/trails/{trail_id}/visibility", headers=admin_headers, json={"visibility": "hidden"})
        assert resp.status_code == 200
        assert resp.json()["moderation_state"] == "hidden"
        assert resp.json()["visibility"] == "public"  # author visibility preserved

    @pytest.mark.asyncio
    async def test_admin_delete_trail(self, client, make_auth_headers, sample_gpx, admin_token):
        headers = await make_auth_headers()
        files = {"gpx": ("del.gpx", sample_gpx, "application/gpx+xml")}
        data = {"title": "To Delete", "activity": "hiking", "difficulty": "easy", "visibility": "public"}
        create = await client.post("/trails", headers=headers, files=files, data=data)
        trail_id = create.json()["id"]

        admin_headers = {"X-Admin-Token": admin_token}
        resp = await client.delete(f"/admin/trails/{trail_id}", headers=admin_headers)
        assert resp.status_code == 200

        # Trail should be gone
        resp = await client.get(f"/trails/{trail_id}")
        assert resp.status_code == 404


class TestHealth:
    """Health check tests."""

    @pytest.mark.asyncio
    async def test_health(self, client):
        resp = await client.get("/health")
        assert resp.status_code == 200
        assert resp.json()["ok"] is True

    @pytest.mark.asyncio
    async def test_root(self, client):
        resp = await client.get("/")
        assert resp.status_code == 200
        assert "PeaksTracker Community API" in resp.json()["name"]