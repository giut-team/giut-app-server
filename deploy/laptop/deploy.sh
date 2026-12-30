#!/usr/bin/env bash
# 사용: deploy.sh <이미지> <GitHub 사용자>   (표준 입력으로 GHCR 토큰)
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")"
image=$1 actor=$2 name=giut-laptop

# 토큰은 이미지를 받는 동안에만 임시 폴더에 둡니다.
DOCKER_CONFIG=$(mktemp -d)
export DOCKER_CONFIG
trap 'rm -rf "$DOCKER_CONFIG"' EXIT
docker login ghcr.io -u "$actor" --password-stdin >/dev/null
docker pull --quiet "$image"

run() {
  docker rm -f "$name" >/dev/null 2>&1 || true
  # 이 노트북 안에서만 열립니다. 외부 접속은 Cloudflare Tunnel이 맡습니다.
  docker run -d --name "$name" --restart unless-stopped --network host \
    --env-file app.env -e SERVER_ADDRESS=127.0.0.1 -e SERVER_PORT=8080 \
    -e JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=50 \
    -v "$PWD/secrets:/run/secrets:ro" \
    --log-opt max-size=10m --log-opt max-file=3 "$1" >/dev/null
}
healthy() {
  for _ in $(seq 1 100); do
    if curl --noproxy '*' -fsS --max-time 5 -o /dev/null http://127.0.0.1:8080/actuator/health/readiness 2>/dev/null; then
      return 0
    fi
    sleep 3
  done
  return 1
}

previous=$(docker inspect --format '{{.Config.Image}}' "$name" 2>/dev/null || true)
echo "배포 시작: $image"
docker stop -t 35 "$name" >/dev/null 2>&1 || true
if run "$image" && healthy; then
  echo "배포 완료: $image"
  # 되돌리기에 쓸 직전 이미지까지만 남깁니다.
  docker image ls "${image%:*}" --format '{{.Repository}}:{{.Tag}}' | while read -r old; do
    [ "$old" = "$image" ] || [ "$old" = "$previous" ] || docker image rm "$old" >/dev/null || true
  done
  exit 0
fi
echo "새 버전이 정상 응답하지 않습니다: $image" >&2
docker logs --tail 60 "$name" >&2 || true
if [ -n "$previous" ] && [ "$previous" != "$image" ]; then
  if run "$previous" && healthy; then echo "이전 버전으로 되돌렸습니다: $previous" >&2
  else echo "이전 버전도 정상 응답하지 않습니다: $previous" >&2; fi
fi
exit 1
