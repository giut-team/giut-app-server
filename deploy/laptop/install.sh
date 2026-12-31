#!/usr/bin/env bash
# 8080에서 바로 요청을 받던 앱(giut-laptop)을 Nginx 뒤로 옮깁니다. 서버 맥북에서 처음 한 번만 실행합니다.
# 사용: sudo bash deploy/laptop/install.sh
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")"
base=${GIUT_BASE:-/opt/giut}
die() { echo "$*" >&2; exit 1; }

[ "$(id -u)" -eq 0 ] || die "sudo로 실행해 주세요."
[ -z "$(docker ps -aq --filter name='^giut-nginx$')" ] || die "이미 설치되어 있습니다."
image=$(docker inspect --format '{{.Config.Image}}' giut-laptop) || die "giut-laptop 컨테이너가 없습니다."
[ -z "$(ss -ltnH '( sport = :8081 or sport = :8082 )')" ] || die "8081이나 8082를 다른 프로그램이 쓰고 있습니다."
if curl --noproxy '*' -s --max-time 5 http://127.0.0.1:9000/status | grep '"state": *"running"' >/dev/null; then
  die "지금 배포 중입니다. 끝난 뒤 다시 실행해 주세요."
fi

# 끝까지 마치지 못하면 원래 앱으로 되돌립니다. Ctrl+C나 SSH 끊김으로 멈춰도 실행됩니다.
phase=prepare
finish() {
  trap '' INT TERM HUP PIPE
  set +e
  if [ "$phase" != done ]; then
    echo "원래대로 되돌립니다." >&2
    docker logs --tail 60 giut-laptop-8081 >&2
    docker rm -f giut-nginx giut-laptop-8081 >/dev/null 2>&1
    # 꺼지는 중인 앱은 켜도 곧 꺼지므로, 다 꺼진 뒤에 켭니다.
    [ "$phase" != switch ] || docker stop -t 35 giut-laptop >/dev/null
    docker start giut-laptop >/dev/null
  fi
  systemctl start giut-deploy.service
}
trap finish EXIT

# 옮기는 동안 새 배포가 끼어들지 않게 합니다.
systemctl stop giut-deploy.service

cp -p "$base/deploy.sh" "$base/deploy.sh.before-nginx"
install -d "$base/nginx"
install -m 644 app.sh "$base/app.sh"
install -m 644 nginx/giut.conf "$base/nginx/giut.conf"
. "$base/app.sh"

write_upstream 8081
docker pull --quiet nginx:stable-alpine
docker run --rm -v "$base/nginx:/etc/nginx/conf.d:ro" nginx:stable-alpine nginx -t || die "Nginx 설정이 잘못됐습니다."

echo "새 앱을 8081에 띄웁니다. (몇 분 걸릴 수 있습니다)"
run_app 8081 "$image" && wait_app 8081 || die "새 앱이 정상 응답하지 않습니다."

echo "8080을 Nginx로 바꿉니다. 여기서 잠깐 끊깁니다."
phase=switch
docker stop -t 35 giut-laptop >/dev/null
docker run -d --name giut-nginx --restart unless-stopped --network host \
  -v "$base/nginx:/etc/nginx/conf.d:ro" \
  --log-opt max-size=10m --log-opt max-file=3 nginx:stable-alpine >/dev/null &&
  wait_route 8081 || die "Nginx로 응답하지 않습니다."

install -m 755 deploy.sh "$base/deploy.sh"
phase=done
docker rm giut-laptop >/dev/null
echo "끝났습니다. 다음 배포부터는 끊기지 않고 바뀝니다."
