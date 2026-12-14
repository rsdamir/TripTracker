"""In-process sliding-window rate limiter."""
from __future__ import annotations

import time
import threading
from collections import defaultdict
from typing import Tuple


class SlidingWindowRateLimiter:
    """Thread-safe sliding-window rate limiter using timestamps."""

    def __init__(self) -> None:
        # key -> list of timestamps
        self._buckets: defaultdict[str, list[float]] = defaultdict(list)
        self._lock = threading.Lock()

    def check(self, key: str, limit: int, window_sec: int = 60) -> Tuple[bool, int]:
        """
        Check if the request is allowed.
        Returns (allowed, remaining).
        """
        now = time.time()
        cutoff = now - window_sec

        with self._lock:
            bucket = self._buckets[key]
            # Remove expired entries
            while bucket and bucket[0] <= cutoff:
                bucket.pop(0)

            if len(bucket) >= limit:
                return False, 0

            bucket.append(now)
            return True, limit - len(bucket)

    def reset(self, key: str) -> None:
        """Reset the bucket for a key (for testing)."""
        with self._lock:
            if key in self._buckets:
                del self._buckets[key]

    def reset_all(self) -> None:
        """Reset all buckets (for testing)."""
        with self._lock:
            self._buckets.clear()


# Global limiter instances
auth_user_ip_limiter = SlidingWindowRateLimiter()
auth_ip_limiter = SlidingWindowRateLimiter()
trail_create_limiter = SlidingWindowRateLimiter()
report_user_limiter = SlidingWindowRateLimiter()
report_ip_limiter = SlidingWindowRateLimiter()
proxy_ip_limiter = SlidingWindowRateLimiter()


def reset_all_limiters() -> None:
    """Reset all rate limiters (for testing)."""
    auth_user_ip_limiter.reset_all()
    auth_ip_limiter.reset_all()
    trail_create_limiter.reset_all()
    report_user_limiter.reset_all()
    report_ip_limiter.reset_all()
    proxy_ip_limiter.reset_all()


def get_client_ip(request: Request) -> str:
    """Extract client IP, honoring X-Forwarded-For when behind trusted proxy."""
    # X-Forwarded-For can be spoofed; only trust first hop if it's RFC1918/loopback
    xff = request.headers.get("x-forwarded-for")
    if xff:
        first = xff.split(",")[0].strip()
        # Only use XFF if it looks like a private/loopback address
        # (meaning we're behind a proxy that added it)
        if _is_private_ip(first):
            return first
    return request.client.host if request.client else "unknown"


def _is_private_ip(ip: str) -> bool:
    """Check if IP is RFC1918 private or loopback."""
    if ip in ("127.0.0.1", "::1", "localhost"):
        return True
    if ip.startswith("10."):
        return True
    if ip.startswith("192.168."):
        return True
    if ip.startswith("172."):
        # 172.16.0.0/12
        try:
            second = int(ip.split(".")[1])
            if 16 <= second <= 31:
                return True
        except (IndexError, ValueError):
            pass
    # IPv6 ULA (fc00::/7) and link-local (fe80::/10)
    if ip.startswith("fc") or ip.startswith("fd") or ip.startswith("fe80"):
        return True
    return False


# Import Request here to avoid circular import
from fastapi import Request  # noqa: E402