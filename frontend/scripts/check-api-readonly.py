#!/usr/bin/env python3
"""GET-only diagnostic. Prints status/shape, never bodies, identities or cookies."""
import argparse
import http.cookiejar
import json
import urllib.error
import urllib.parse
import urllib.request


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base-url', required=True, help='Server origin; no /api/v1 suffix')
    args = parser.parse_args()
    url = urllib.parse.urlsplit(args.base_url)
    if (url.scheme not in ('https', 'http') or not url.hostname or url.username or url.password
            or url.query or url.fragment or url.path not in ('', '/')
            or (url.scheme != 'https' and url.hostname not in ('localhost', '127.0.0.1', '::1'))):
        parser.error('Use an HTTPS origin (HTTP allowed only for loopback); no credentials/path/query')
    origin = args.base_url.rstrip('/')
    jar = http.cookiejar.CookieJar()  # In memory only, never printed or written to disk.
    opener = urllib.request.build_opener(NoRedirect(), urllib.request.HTTPCookieProcessor(jar))
    checks = []

    def read(path):
        request = urllib.request.Request(origin + '/api/v1' + path, headers={'Accept': 'application/json'}, method='GET')
        try:
            response = opener.open(request, timeout=15)
        except urllib.error.HTTPError as failure:
            response = failure
        except (urllib.error.URLError, TimeoutError, OSError):
            print(f'{path}: NETWORK_ERROR (no HTTP response verified)')
            return None, None
        with response:
            status = response.status
            raw = response.read(1_048_577)
            try:
                body = json.loads(raw) if len(raw) <= 1_048_576 else None
            except (ValueError, UnicodeDecodeError):
                body = None
        print(f'{path}: HTTP {status}')
        return status, body

    status, body = read('/catalog/products?page=0&size=3')
    valid = status == 200 and isinstance(body, dict) and isinstance(body.get('items'), list)
    checks.append(valid)
    if valid:
        entries = body['items']
        print(f"  totalElements={body.get('totalElements')}; returned={len(entries)}; nullCovers={sum(isinstance(p, dict) and p.get('cover') is None for p in entries)}")
        print('  Content provenance is NOT certified: fixtures are not production data.')
    status, body = read('/auth/csrf')
    valid = (status == 200 and isinstance(body, dict) and isinstance(body.get('token'), str)
             and bool(body['token']) and body.get('headerName') == 'X-CSRF-TOKEN'
             and body.get('parameterName') == '_csrf')
    checks.append(valid)
    print(f'  CSRF read shape valid={valid}; no token disclosed')
    status, body = read('/auth/me')
    valid = status == 401 or (status == 200 and isinstance(body, dict) and isinstance(body.get('id'), str))
    checks.append(valid)
    print(f'  Session read valid={valid}; anonymous={status == 401}')
    status, body = read('/cart')
    valid = (status == 200 and isinstance(body, dict) and isinstance(body.get('lines'), list)
             and isinstance(body.get('version'), str))
    checks.append(valid)
    print(f'  Cart read shape valid={valid}')
    print('No POST/PUT/PATCH/DELETE sent. No catalog/stock/database rows edited or seeded.')
    print('NOT VERIFIED: browser cookies/SameSite/CSRF enforcement, login/logout, cart writes, mail, RBAC or production readiness.')
    return 0 if all(checks) else 1


if __name__ == '__main__':
    raise SystemExit(main())
