// CI/CD pipeline for payments-ledger-service.
//
// Every branch: unit tests, integration tests (Testcontainers), coverage gate, image build.
// main only, when configured: push the image and roll it out to Kubernetes, undoing the
// rollout automatically if the new pods do not become ready.
//
// Agent requirements: JDK 21 and access to a Docker daemon (Testcontainers + image build).
// ci/jenkins/ has a ready-made local Jenkins that meets them.
pipeline {
    agent any

    options {
        timeout(time: 30, unit: 'MINUTES')
        buildDiscarder(logRotator(numToKeepStr: '20'))
        disableConcurrentBuilds()
    }

    parameters {
        booleanParam(name: 'DEPLOY', defaultValue: false, description: 'Push the image and deploy to Kubernetes (main branch only)')
    }

    environment {
        IMAGE_NAME = 'payments-ledger-service'
        // REGISTRY comes from the job or agent environment, e.g. europe-west1-docker.pkg.dev/<project>/payments
        K8S_NAMESPACE = 'payments'
    }

    stages {
        stage('Checkout') {
            steps {
                checkout scm
                script {
                    env.IMAGE_TAG = sh(script: 'git rev-parse --short=12 HEAD', returnStdout: true).trim()
                    // `branch 'main'` only works in multibranch jobs (BRANCH_NAME). A plain pipeline job
                    // sets GIT_BRANCH instead, e.g. "origin/main", so check both.
                    def branchName = env.BRANCH_NAME ?: env.GIT_BRANCH?.replaceFirst('^origin/', '')
                    env.IS_MAIN = (branchName == 'main') ? 'true' : 'false'
                }
            }
        }

        stage('Unit tests') {
            steps {
                sh './mvnw -B -ntp test'
            }
        }

        stage('Integration tests & coverage') {
            steps {
                // Re-runs the (fast) unit tests so JaCoCo can merge both reports for the 80% gate.
                sh './mvnw -B -ntp verify'
            }
        }

        stage('Validate Kubernetes manifests') {
            when { expression { sh(script: 'command -v kubectl', returnStatus: true) == 0 } }
            steps {
                sh '''
                  cp k8s/overlays/kind/secrets.env.example k8s/overlays/kind/secrets.env
                  cp k8s/overlays/kind/postgres.env.example k8s/overlays/kind/postgres.env
                  kubectl kustomize k8s/overlays/kind > target/rendered-kind.yaml
                  kubectl kustomize k8s/base > target/rendered-base.yaml
                '''
            }
        }

        stage('Build image') {
            steps {
                sh 'docker build -t "$IMAGE_NAME:$IMAGE_TAG" .'
            }
        }

        stage('Push image') {
            when {
                expression { env.IS_MAIN == 'true' && params.DEPLOY && env.REGISTRY }
            }
            steps {
                withCredentials([usernamePassword(credentialsId: 'registry-credentials',
                        usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD')]) {
                    sh '''
                      echo "$REGISTRY_PASSWORD" | docker login "${REGISTRY%%/*}" -u "$REGISTRY_USER" --password-stdin
                      docker tag "$IMAGE_NAME:$IMAGE_TAG" "$REGISTRY/$IMAGE_NAME:$IMAGE_TAG"
                      docker push "$REGISTRY/$IMAGE_NAME:$IMAGE_TAG"
                    '''
                }
            }
        }

        stage('Deploy to Kubernetes') {
            when {
                expression { env.IS_MAIN == 'true' && params.DEPLOY && env.REGISTRY }
            }
            steps {
                withCredentials([file(credentialsId: 'kubeconfig', variable: 'KUBECONFIG')]) {
                    sh '''
                      kubectl -n "$K8S_NAMESPACE" set image deployment/payments-ledger-service \
                        app="$REGISTRY/$IMAGE_NAME:$IMAGE_TAG"
                      if ! kubectl -n "$K8S_NAMESPACE" rollout status deployment/payments-ledger-service --timeout=300s; then
                        echo "Rollout failed, rolling back"
                        kubectl -n "$K8S_NAMESPACE" rollout undo deployment/payments-ledger-service
                        exit 1
                      fi
                    '''
                }
            }
        }
    }

    post {
        always {
            junit allowEmptyResults: true, testResults: 'target/surefire-reports/*.xml, target/failsafe-reports/*.xml'
            archiveArtifacts allowEmptyArchive: true, artifacts: 'target/site/jacoco/**, target/rendered-*.yaml'
        }
    }
}
