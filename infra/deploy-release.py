"""Install the repository's Compose release through SSM. Use AWS credentials with SSM access."""
import argparse
import base64
import json
import os
from pathlib import Path
import re
import subprocess

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("instance")
parser.add_argument("commit")
args = parser.parse_args()
if not re.fullmatch(r"i-[0-9a-f]+", args.instance) or not re.fullmatch(r"[0-9a-f]{40}", args.commit):
    parser.error("Expected an EC2 instance ID and a full commit SHA")

root = Path(__file__).resolve().parents[1]
commands = ["set -eu", "cloud-init status --wait", "install -d -m 700 /opt/channel-allocation"]
for source, target in [("compose.yml", "compose.yml"), ("infra/start-release.sh", "start-release.sh"), ("infra/reset-reviewer.sh", "reset-reviewer.sh")]:
    content = base64.b64encode((root / source).read_bytes()).decode("ascii")
    commands.append(f"echo '{content}' | base64 -d > /opt/channel-allocation/{target}")
commands.append(f"bash /opt/channel-allocation/start-release.sh {args.commit}")
request = {
    "InstanceIds": [args.instance],
    "DocumentName": "AWS-RunShellScript",
    "Parameters": {"commands": commands},
}
subprocess.run(
    [os.environ.get("AWS_BIN", "aws"), "ssm", "send-command", "--cli-input-json", json.dumps(request),
     "--query", "Command.CommandId", "--output", "text"],
    check=True,
)
