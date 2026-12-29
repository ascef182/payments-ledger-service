# Local Jenkins

Runs the repository's `Jenkinsfile` on your machine, with Docker available for Testcontainers.

```bash
docker build -t payments-jenkins ci/jenkins
docker run -d --name payments-jenkins -p 8081:8080 \
  -e JENKINS_ADMIN_PASSWORD='choose-a-password' \
  -v /var/run/docker.sock:/var/run/docker.sock \
  -v "$(pwd)":/workspace/repo:ro \
  --group-add "$(stat -c %g /var/run/docker.sock)" \
  payments-jenkins
```

Open http://localhost:8081, sign in as `admin`, and run the `payments-ledger-service` job.
The job clones the mounted repository, so commit your changes before you run it.

Mounting the Docker socket gives the Jenkins container full control of the host's Docker.
That is fine for a local machine; on a shared server use dedicated build agents instead.
