# 앱을 띄우고 바꾸는 함수입니다. 실행하지 않고 다른 스크립트에서 불러 씁니다.
# 앱은 8081과 8082 중 한 포트에서 돌고, Nginx(8080)가 upstream.conf에 적힌 포트로 요청을 넘깁니다.
APP_BASE=$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")
APP_UPSTREAM=$APP_BASE/nginx/upstream.conf
APP_HEALTH_PATH=/actuator/health/readiness

# 지금 요청을 받는 포트
live_port() { sed -n 's/.*127\.0\.0\.1:\(808[12]\);.*/\1/p' "$APP_UPSTREAM"; }
app_name() { echo "giut-laptop-$1"; }

run_app() { # 포트 이미지 [재시작 정책]
  docker rm -f "$(app_name "$1")" >/dev/null 2>&1 || true
  # 이 노트북 안에서만 열립니다. 외부 접속은 Cloudflare Tunnel이 맡습니다.
  # 배포하는 동안 앱 두 개가 함께 뜨므로 힙은 하나에 메모리의 25%까지만 씁니다.
  docker run -d --name "$(app_name "$1")" --restart "${3:-unless-stopped}" --network host \
    --env-file "$APP_BASE/app.env" -e SERVER_ADDRESS=127.0.0.1 -e SERVER_PORT="$1" \
    -e JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=25 \
    -v "$APP_BASE/secrets:/run/secrets:ro" \
    --log-opt max-size=10m --log-opt max-file=3 "$2" >/dev/null
}

wait_app() { # 포트
  for _ in $(seq 1 "${GIUT_HEALTH_TRIES:-100}"); do
    if curl --noproxy '*' -fsS --max-time 5 -o /dev/null "http://127.0.0.1:$1$APP_HEALTH_PATH" 2>/dev/null; then
      return 0
    fi
    sleep 3
  done
  return 1
}

write_upstream() { # 포트
  echo "upstream giut_app { server 127.0.0.1:$1; }" > "$APP_UPSTREAM.new" && mv "$APP_UPSTREAM.new" "$APP_UPSTREAM"
}

# Nginx가 이 포트의 앱으로 넘기는지, 응답에 붙은 앱 주소로 확인합니다.
wait_route() { # 포트
  for _ in $(seq 1 10); do
    sleep 1
    if curl --noproxy '*' -fsS --max-time 5 -D - -o /dev/null "http://127.0.0.1:8080$APP_HEALTH_PATH" 2>/dev/null |
      grep -i "^x-giut-app: 127\.0\.0\.1:$1" >/dev/null; then
      return 0
    fi
  done
  return 1
}

route_to() { # 포트
  write_upstream "$1" && docker exec giut-nginx nginx -s reload && wait_route "$1"
}

# 새 앱이 정상일 때만 요청을 넘기고 이전 앱을 끕니다. 실패하면 이전 앱이 계속 요청을 받습니다.
replace_app() { # 이미지
  local old new
  old=$(live_port)
  if [ "$old" = 8081 ]; then new=8082; else new=8081; fi
  # 확인하는 동안 서버가 꺼졌다 켜져도 새 앱이 이전 앱과 함께 뜨지 않게, 정상일 때만 자동 재시작을 켭니다.
  if run_app "$new" "$1" no && wait_app "$new" &&
    docker update --restart unless-stopped "$(app_name "$new")" >/dev/null; then
    if route_to "$new"; then
      # 처리하던 요청을 마칠 시간을 줍니다.
      docker stop -t 35 "$(app_name "$old")" >/dev/null 2>&1 || true
      docker rm -f "$(app_name "$old")" >/dev/null 2>&1 || true
      return 0
    fi
    echo "Nginx가 새 앱으로 넘기지 못해 이전 앱으로 되돌립니다." >&2
    route_to "$old" || true
  fi
  docker logs --tail 60 "$(app_name "$new")" >&2 || true
  docker rm -f "$(app_name "$new")" >/dev/null 2>&1 || true
  return 1
}
