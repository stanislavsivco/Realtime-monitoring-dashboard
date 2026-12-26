import os
import platform
import re
import sys

os.environ.setdefault("AGENT_API_KEY", "machine-id-check-only")

import agent


def check():
    if agent.machineid is None:
        return "py-machineid is not installed"
    try:
        if not agent.machineid.id():
            return "the OS returned an empty machine ID"
        first = agent.machineid.hashed_id(agent.MACHINE_ID_APP)
        second = agent.machineid.hashed_id(agent.MACHINE_ID_APP)
    except Exception as e:
        return f"{type(e).__name__}: {e}"
    if not re.fullmatch(r"[0-9a-f]{64}", first):
        return "the hash is not 64 lowercase hex characters"
    if first != second:
        return "two reads returned different hashes"
    return None


def main():
    system = f"{platform.system()} {platform.release()} ({platform.machine()})"
    error = check()
    if error:
        print(f"[machineid] FAIL on {system}: {error}")
        return 1
    print(f"[machineid] OK on {system}")
    return 0


if __name__ == "__main__":
    sys.exit(main())