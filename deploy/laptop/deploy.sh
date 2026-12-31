#!/usr/bin/env bash
# 사용: deploy.sh <이미지> <GitHub 사용자>   (표준 입력으로 GHCR 토큰)
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")"
. ./app.sh
image=$1 actor=$2

# 토큰은 이미지를 받는 동안에만 임시 폴더에 둡니다.
DOCKER_CONFIG=$(mktemp -d)
export DOCKER_CONFIG
trap 'rm -rf "$DOCKER_CONFIG"' EXIT
docker login ghcr.io -u "$actor" --password-stdin >/dev/null
docker pull --quiet "$image"

previous=$(docker inspect --format '{{.Config.Image}}' "$(app_name "$(live_port)")" 2>/dev/null || true)
echo "배포 시작: $image"
if ! replace_app "$image"; then
  echo "새 버전을 쓰지 못해 이전 버전이 계속 응답합니다: $image" >&2
  exit 1
fi
echo "배포 완료: $image"
# 되돌리기에 쓸 직전 이미지까지만 남깁니다.
docker image ls "${image%:*}" --format '{{.Repository}}:{{.Tag}}' | while read -r old; do
  [ "$old" = "$image" ] || [ "$old" = "$previous" ] || docker image rm "$old" >/dev/null || true
done
