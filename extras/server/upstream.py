"""Credentialed provider calls must use the configured HTTPS origin."""
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, build_opener


class _NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def urlopen(request, *, timeout):
    url = request if isinstance(request, str) else request.full_url
    target = urlsplit(url)
    if (target.scheme != "https" or not target.hostname or target.username is not None
            or target.password is not None or target.fragment):
        raise ValueError("上游地址必须为 HTTPS 且不能内嵌凭据或片段")
    return build_opener(_NoRedirect()).open(request, timeout=timeout)
