# Local Jenkins

Runs the repository's `Jenkinsfile` on your machine, end to end: unit and integration tests (Testcontainers),
coverage gate, image build, push to a local registry and deploy to the kind cluster with automatic rollback.
Tested on macOS (Apple Silicon, Docker Desktop with 8 GB of memory) and should work on Linux.

## 1. Start the cluster and the registry

```bash
./scripts/kind-up.sh      # creates the cluster, the registry on localhost:5001, and deploys the app
```

## 2. Build the Jenkins image

```bash
docker build -t payments-jenkins ci/jenkins
```

## 3. Create the environment file (outside the repository)

Jenkins gets its secrets from an environment file that is **never** committed. Create it with owner-only permissions:

```bash
umask 077
mkdir -p ~/.config/payments-jenkins
{
  printf 'JENKINS_ADMIN_PASSWORD=%s\n' 'choose-a-password'
  printf 'REGISTRY_USER=local\nREGISTRY_PASSWORD=local\n'   # the local registry has no authentication
  printf 'KUBECONFIG_B64=%s\n' "$(kind get kubeconfig --name payments --internal | base64 | tr -d '\n')"
} > ~/.config/payments-jenkins/jenkins.env
```

The kubeconfig is generated with `--internal`, so it points at `payments-control-plane`, which the Jenkins container can reach on the `kind` network.
If you recreate the cluster, create the file again.

## 4. Run it

```bash
# GID of the Docker socket as seen from a container (works on macOS and Linux; `stat -c` on the host does not).
DOCKER_GID="$(docker run --rm -v /var/run/docker.sock:/var/run/docker.sock alpine stat -c %g /var/run/docker.sock)"

docker run -d --name payments-jenkins -p 8081:8080 \
  --network kind \
  --env-file ~/.config/payments-jenkins/jenkins.env \
  -v /var/run/docker.sock:/var/run/docker.sock \
  -v "$(pwd)":/workspace/repo:ro \
  --group-add "$DOCKER_GID" \
  payments-jenkins
```

Open http://localhost:8081, sign in as `admin` and run the `payments-ledger-service` job.

- The job builds the **last commit on `main`** of the mounted repository, so commit your changes first. Uncommitted changes are not built.
- The first run creates the job and its parameters; run it again to use `DEPLOY`.
- `DEPLOY=true` (main only) pushes `localhost:5001/payments-ledger-service:<sha>` and runs `kubectl set image`. If the rollout does not finish in 5 minutes, the pipeline runs `kubectl rollout undo` and fails.

To stop: `docker rm -f payments-jenkins`. Jenkins home is not persisted, so the job is recreated from `casc.yaml` on each start.

## Notes

- Mounting the Docker socket gives the Jenkins container full control of the host's Docker. That is fine for a local machine; on a shared server use dedicated build agents instead.
- `TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal` is set in the image. Testcontainers in the Jenkins container must reach the containers it starts through the host, not through the bridge gateway.
- The Docker CLI and buildx come from Debian's `docker-cli` and `docker-buildx` packages. `docker.io` would install the daemon too.

## Rollback drill (how it was verified)

To check the rollback without touching `main`, make a **local, unpushed** commit that breaks the image, run the job with `DEPLOY=true`, and then drop the commit:

```bash
# e.g. in Dockerfile, add to the ENV block:  SERVER_PORT=9999
git commit -am "chore: temporary rollback drill, do not push"
# run the job with DEPLOY=true: the rollout times out, the pipeline logs "Rollout failed, rolling back"
git reset --hard HEAD~1
```

A break that the tests catch (for example, moving the actuator port in `application.yml`) fails earlier, at `ApiSecurityIT`, and never reaches the deploy stage. The drill has to be something only the cluster can see.
