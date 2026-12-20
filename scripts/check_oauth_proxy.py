"""Opt-in loopback HTTPS OAuth edge check. Never follows redirects or contacts providers."""

import argparse
import http.cookiejar
import json
from pathlib import Path
import ssl
import urllib.error
import urllib.parse
import urllib.request


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, request, response, code, message, headers, new_url):
        return None


def check(origin, authorization_origin=None):
    parsed = urllib.parse.urlsplit(origin)
    if (
        parsed.scheme != "https"
        or parsed.hostname not in {"localhost", "127.0.0.1", "::1"}
        or parsed.path not in {"", "/"}
        or parsed.query
        or parsed.fragment
        or parsed.username
    ):
        raise ValueError("Only an explicit loopback HTTPS origin is allowed")
    origin = origin.rstrip("/")
    authorization_origin = (authorization_origin or origin).rstrip("/")
    results = {}
    for provider, expected_host in [("google", "accounts.google.com"), ("discord", "discord.com")]:
        jar = http.cookiejar.CookieJar()
        opener = urllib.request.build_opener(
            NoRedirect(),
            urllib.request.HTTPCookieProcessor(jar),
            urllib.request.HTTPSHandler(context=ssl._create_unverified_context()),
        )

        def get(path):
            try:
                with opener.open(origin + path, timeout=15) as response:
                    return response.status, response.headers, response.read()
            except urllib.error.HTTPError as response:
                return response.code, response.headers, response.read()

        status, headers, _ = get("/oauth2/authorization/" + provider)
        assert status == 302, "OAuth initiation did not reach Spring"
        location = urllib.parse.urlsplit(headers["Location"])
        query = urllib.parse.parse_qs(location.query)
        assert location.scheme == "https" and location.hostname == expected_host
        assert query.get("redirect_uri") == [authorization_origin + "/login/oauth2/code/" + provider], (
            "Unexpected provider callback origin"
        )
        state = query.get("state", [""])[0]
        assert state
        cookies = list(jar)
        assert any(c.name == "JSESSIONID" and c.secure for c in cookies), (
            "HTTPS OAuth session must have Secure cookie"
        )
        # Simulate a provider cancellation, exercising session/state callback routing without a code/token exchange.
        status, headers, _ = get(
            "/login/oauth2/code/"
            + provider
            + "?"
            + urllib.parse.urlencode({"error": "access_denied", "state": state})
        )
        assert status == 302, "Provider callback fell through to the SPA"
        returned = urllib.parse.urlsplit(urllib.parse.urljoin(origin, headers["Location"]))
        assert (
            returned.scheme == parsed.scheme
            and returned.netloc == parsed.netloc
            and returned.path == "/login"
        )
        assert urllib.parse.parse_qs(returned.query).get("oauth_error") == ["access_denied"], (
            "Callback session/state was not recovered"
        )
        results[provider] = {
            "authorization": 302,
            "providerHost": expected_host,
            "callbackOriginCorrect": True,
            "secureSessionCookie": True,
            "cancelledCallback": 302,
            "stateRecovered": True,
        }
    # Keep the frontend one-time-code handler and stale-JWT rejection separate from backend callback routes.
    opener = urllib.request.build_opener(
        NoRedirect(), urllib.request.HTTPSHandler(context=ssl._create_unverified_context())
    )
    with opener.open(origin + "/oauth2/redirect", timeout=15) as response:
        assert response.status == 200 and "text/html" in response.headers.get("Content-Type", "")
    try:
        opener.open(origin + "/oauth2/redirect?token=SYNTHETIC_STALE_TOKEN", timeout=15)
        raise AssertionError("Stale token not rejected")
    except urllib.error.HTTPError as response:
        assert response.code == 302 and "oauth_error=" in response.headers["Location"]
    return {
        "complete": True,
        "providers": results,
        "spaHandoffPreserved": True,
        "staleTokenRejected": True,
        "externalRequests": 0,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--origin", required=True)
    parser.add_argument("--authorization-origin")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    report = check(args.origin, args.authorization_origin)
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(
        "OAuth edge: Google + Discord 302, configured callbacks, Secure session, state recovery and SPA handoff passed; zero provider requests."
    )


if __name__ == "__main__":
    main()
