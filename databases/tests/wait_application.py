"""Wait for the actual packaged app, including seeded test admin authentication."""

import json
import os
import time
from urllib.error import URLError
from urllib.request import Request, urlopen

base = os.getenv("CINEGRAPH_TEST_URL", "http://127.0.0.1:8080")
deadline = time.monotonic() + 120
body = json.dumps(
    {"username": os.environ["ADMIN_USERNAME"], "password": os.environ["ADMIN_PASSWORD"]}
).encode()
while time.monotonic() < deadline:
    try:
        with urlopen(
            Request(
                base + "/api/auth/login", body, {"Content-Type": "application/json"}
            ),
            timeout=5,
        ) as r:
            if json.load(r)["account"]["role"] == "ADMIN":
                print("Application and fixture admin ready", flush=True)
                break
    except (URLError, TimeoutError):
        time.sleep(2)
else:
    raise SystemExit("Application readiness timed out")
