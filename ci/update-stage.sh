#!/usr/bin/env bash
# Sets the stage for the "update Portainer" part of the walkthrough, with a registry on this machine
# that decides what the newest Portainer is.
#   begin   puts the test Portainer aside and starts an older one, with one stack
#   broken  makes the newest image one that damages the data and stops
#   good    makes the newest image the real, current Portainer
#   end     brings the test Portainer back for the next walkthrough
set -u
REF=localhost:5000/portainer/portainer-ce:lts
OLD=portainer/portainer-ce:2.39.9
P=http://localhost:9000
PASSWORD=stacks-test-password
# The tag on this machine stays on the old image, as on a server that has not downloaded yet.
newest() { docker tag "$1" $REF && docker push -q $REF > /dev/null && docker tag $OLD $REF; }
case "$1" in
  begin)
    docker pull -q $OLD; docker pull -q portainer/portainer-ce:lts
    docker start registry 2> /dev/null || docker run -d --name registry -p 5000:5000 registry:2
    sleep 2
    newest $OLD
    docker stop portainer > /dev/null && docker rename portainer portainer-main
    printf %s "$PASSWORD" > out/portainer/admin-password
    docker volume create portainer-older > /dev/null
    docker run -d --name portainer --restart=always -p 9000:9000 -v /var/run/docker.sock:/var/run/docker.sock \
      -v portainer-older:/data -v "$PWD/out/portainer/admin-password:/tmp/portainer_password:ro" \
      $REF --admin-password-file /tmp/portainer_password
    for _ in $(seq 1 30); do curl -sf $P/api/system/status > /dev/null && break; sleep 2; done
    JWT=$(curl -s -X POST -H "Content-Type: application/json" -d "{\"Username\":\"admin\",\"Password\":\"$PASSWORD\"}" $P/api/auth | python3 -c "import json,sys; print(json.load(sys.stdin)['jwt'])")
    curl -s -o /dev/null -X POST -H "Authorization: Bearer $JWT" -F Name=primary -F EndpointCreationType=1 $P/api/endpoints
    curl -s -o /dev/null -X POST -H "Authorization: Bearer $JWT" -H "Content-Type: application/json" \
      -d '{"name":"keep","stackFileContent":"services: {a: {image: \"busybox:1.36\", command: sleep 36000}}"}' "$P/api/stacks/create/standalone/string?endpointId=1"
    ;;
  broken)
    printf 'FROM busybox:1.36\nENTRYPOINT ["sh","-c","echo damaged > /data/portainer.db; echo cannot open the database; exit 1"]\n' | docker build -q -t broken-portainer -
    newest broken-portainer
    ;;
  good) newest portainer/portainer-ce:lts ;;
  end)
    docker rm -f portainer keep-a-1 > /dev/null
    docker volume rm portainer-older > /dev/null
    docker rename portainer-main portainer && docker start portainer
    ;;
esac
