#!/usr/bin/env python3
"""배포하는 동안 요청이 실패한 시간을 잽니다. Ctrl+C를 누르면 결과를 보여 줍니다.

사용: python3 measure-downtime.py [주소]
"""
import sys
import threading
import time
import urllib.request

URL = sys.argv[1] if len(sys.argv) > 1 else "https://api-dev.giut.store/actuator/health/readiness"
INTERVAL = 0.2
results = []


def check(started):
    app = "-"
    try:
        request = urllib.request.Request(URL, headers={"User-Agent": "downtime-check"})
        with urllib.request.urlopen(request, timeout=5) as response:
            result, app = str(response.status), response.headers.get("X-Giut-App", "-")
    except urllib.error.HTTPError as error:
        result = str(error.code)
    except OSError as error:
        result = type(error).__name__
    results.append((started, result, app))


def clock(seconds):
    return time.strftime("%H:%M:%S", time.localtime(seconds)) + f".{int(seconds % 1 * 10)}"


print(f"{URL}\n{INTERVAL}초마다 요청합니다. 배포가 끝나면 Ctrl+C를 누르세요.")
try:
    while True:
        threading.Thread(target=check, args=(time.time(),), daemon=True).start()
        time.sleep(INTERVAL)
except KeyboardInterrupt:
    time.sleep(5)  # 아직 답을 기다리는 요청

outages, down_since, last_app = [], None, None
for started, result, app in sorted(results):
    if result == "200":
        if down_since:
            outages.append((down_since, started))
            down_since = None
        if app != last_app:
            print(f"{clock(started)} 응답한 앱: {app}")
            last_app = app
    elif down_since is None:
        down_since = started
        print(f"{clock(started)} 실패 시작: {result}")
if down_since:
    outages.append((down_since, max(results)[0]))
for start, end in outages:
    print(f"{clock(start)} ~ {clock(end)} 끊김: {end - start:.1f}초")
failed = sum(result != "200" for _, result, _ in results)
print(f"요청 {len(results)}건 중 실패 {failed}건, 끊긴 시간 합계 {sum(end - start for start, end in outages):.1f}초")
