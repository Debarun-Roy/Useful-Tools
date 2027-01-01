"""End-to-end guest session check against the local Vite proxy and Tomcat.

Run after starting the local application with scripts/local/dev.py start.
Uses a standard-library cookie jar and prints no cookie or CSRF values.
"""
import http.cookiejar
import json
import urllib.error
import urllib.request


class LocalApi:
    def __init__(self, port):
        self.port = port
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(
            urllib.request.ProxyHandler({}),
            urllib.request.HTTPCookieProcessor(self.jar),
        )

    def request(self, path, method='GET'):
        request = urllib.request.Request(
            f'http://127.0.0.1:{self.port}/api/{path}',
            method=method,
            headers={
                'Host': f'localhost:{self.port}',
                'Origin': 'http://localhost:5173',
                'Accept': 'application/json',
            },
        )
        try:
            response = self.opener.open(request, timeout=10)
        except urllib.error.HTTPError as error:
            response = error
        raw = response.read()
        try:
            data = json.loads(raw)
        except ValueError:
            data = {}
        return response.code, data, response.headers


def verify(port):
    client = LocalApi(port)
    status, _, _ = client.request('tools/status')
    assert status == 401, (port, 'unauthenticated status', status)

    status, login, headers = client.request('auth/login-guest', 'POST')
    assert status == 200 and login.get('success'), (port, 'guest login', status)
    session_cookies = [cookie for cookie in client.jar if cookie.name == 'JSESSIONID']
    assert len(session_cookies) == 1, (port, 'expected one container session cookie')
    assert session_cookies[0].path == '/'
    assert session_cookies[0].has_nonstandard_attr('HttpOnly')
    issued_session_cookies = [
        value for key, value in headers.items()
        if key.lower() == 'set-cookie' and value.startswith('JSESSIONID=')
    ]
    assert len(issued_session_cookies) == 1, (port, 'login must issue one session cookie')

    routes = (
        'tools/status',
        'search/trending?limit=6',
        'emotes/categories?type=all',
        'backend-support/catalog',
        'auth/session-status',
    )
    for route in routes:
        status, data, response_headers = client.request(route)
        assert status == 200, (port, route, status, data.get('errorCode'))
        assert data.get('success'), (port, route, 'response contract failed')
        assert not any(
            key.lower() == 'set-cookie' and value.startswith('JSESSIONID=')
            for key, value in response_headers.items()
        ), (port, route, 'a new session cookie was issued after login')

    _, session_status, _ = client.request('auth/session-status')
    assert session_status['data']['username'] == 'Guest User'
    assert session_status['data']['role'] == 'guest'
    assert 'sessionId' not in session_status['data']
    assert len([cookie for cookie in client.jar if cookie.name == 'JSESSIONID']) == 1


for api_port in (5173, 8080):
    verify(api_port)

print('PASS Guest session cookie jar: pre-login 401, one session cookie, and authenticated protected GETs through Vite and Tomcat')
