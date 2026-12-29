# A local Jenkins that can run this repository's Jenkinsfile:
# JDK 21 (from the base image), Docker CLI + buildx (talking to the host's daemon), kubectl and the plugins in plugins.txt.
FROM jenkins/jenkins:lts-jdk21

USER root
# docker-cli is the client only; docker.io would also install a daemon. buildx is needed for `RUN --mount` in the Dockerfile.
# The architecture comes from dpkg, so the kubectl download matches the machine (arm64 on Apple Silicon, amd64 elsewhere).
RUN apt-get update \
 && apt-get install -y --no-install-recommends docker-cli docker-buildx git curl ca-certificates \
 && arch="$(dpkg --print-architecture)" \
 && curl -fsSLo /usr/local/bin/kubectl "https://dl.k8s.io/release/$(curl -fsSL https://dl.k8s.io/release/stable.txt)/bin/linux/${arch}/kubectl" \
 && chmod +x /usr/local/bin/kubectl \
 && rm -rf /var/lib/apt/lists/*

USER jenkins
# The job checks out the repository mounted at /workspace/repo, owned by another user.
RUN git config --global --add safe.directory '*'
COPY plugins.txt /usr/share/jenkins/ref/plugins.txt
RUN jenkins-plugin-cli --plugin-file /usr/share/jenkins/ref/plugins.txt

COPY casc.yaml /var/jenkins_home/casc.yaml
# Testcontainers runs in the host's Docker, so it must reach the published ports through the host, not this container.
ENV CASC_JENKINS_CONFIG=/var/jenkins_home/casc.yaml \
    JAVA_OPTS="-Djenkins.install.runSetupWizard=false -Dhudson.plugins.git.GitSCM.ALLOW_LOCAL_CHECKOUT=true" \
    TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal
