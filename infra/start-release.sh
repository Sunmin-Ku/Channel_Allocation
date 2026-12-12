#!/usr/bin/env bash
# Executed as root through SSM, after the Compose file has been installed.
set -euo pipefail
umask 077
tag=${1:?Supply a published full commit SHA}
[[ "$tag" =~ ^[0-9a-f]{40}$ ]]
mountpoint -q /srv/workbench
export AWS_DEFAULT_REGION=us-east-1
account=$(aws sts get-caller-identity --query Account --output text)
registry="$account.dkr.ecr.$AWS_DEFAULT_REGION.amazonaws.com"
aws ecr get-login-password | docker login --username AWS --password-stdin "$registry"
export BACKEND_IMAGE="$registry/channel-allocation/backend:$tag"
export FRONTEND_IMAGE="$registry/channel-allocation/frontend:$tag"
export FRONTEND_BIND=0.0.0.0 FRONTEND_PORT=80 WORKBENCH_CLOUD_ORIGIN=true
export POSTGRES_DATA_SOURCE=/srv/workbench/postgres
read_secret() {
  aws ssm get-parameter --name "/channel-allocation/review/$1" --with-decryption --query Parameter.Value --output text
}
DATABASE_PASSWORD=$(read_secret database-password)
ORIGIN_SECRET=$(read_secret origin-secret)
ANTHROPIC_API_KEY=$(read_secret anthropic-api-key)
export DATABASE_PASSWORD ORIGIN_SECRET ANTHROPIC_API_KEY AI_CHAT_MODEL=anthropic
cd /opt/channel-allocation
docker compose pull
docker compose up -d --no-build --wait --wait-timeout 180
