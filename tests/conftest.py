import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from pyhttp.app import build_router  # noqa: E402
from pyhttp.metrics import Metrics  # noqa: E402
from pyhttp.server_async import AsyncServer  # noqa: E402
from pyhttp.server_threaded import ThreadedServer  # noqa: E402


@pytest.fixture(params=["threaded", "async"])
def server(request, tmp_path):
    """A running server (both modes) on a free port, serving files from a temp folder."""
    metrics = Metrics()
    router = build_router(tmp_path, metrics)
    srv = (ThreadedServer(router, metrics, workers=8, idle_timeout=2.0) if request.param == "threaded"
           else AsyncServer(router, metrics, idle_timeout=2.0))
    port = srv.start(0)
    yield {"port": port, "metrics": metrics, "dir": tmp_path, "mode": request.param}
    srv.close()
