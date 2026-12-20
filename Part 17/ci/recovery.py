"""Build the previous release source with a reserved, forward-only Android build number."""
import hashlib
import json
import os
import pathlib
import re
import subprocess
import sys

Path = pathlib.Path
tmp = Path(os.environ["RUNNER_TEMP"])
manifest = json.loads(Path("update-manifest.json").read_text())
old = json.loads((tmp / "update-manifest.json").read_text())
tag = "v" + manifest["versionName"]
prior = "v" + old["versionName"]
code = manifest["versionCode"] + 1
root = tmp / "restore-source" / "Part 17"
apk = Path("JARVIS-Recovery-" + tag + ".apk")
assert all(re.fullmatch(r"v\d+\.\d+\.\d+", v) for v in [tag, prior])
assert old["signerSha256"] == manifest["signerSha256"]
assert manifest["versionCode"] > old["versionCode"] + int(old.get("recoveryReserved", False))
assert code <= 2100000000

if sys.argv[1] == "prepare":
    gradle = root / "app/build.gradle.kts"
    source = gradle.read_text()
    assert re.search(r'(?m)^\s*versionName\s*=\s*"'+re.escape(prior[1:])+r'"\s*$',source)
    assert re.search(r'(?m)^\s*versionCode\s*=\s*'+str(old["versionCode"])+r'\s*$',source)
    source, a = re.subn(r'(?m)^([ \t]*versionCode\s*=\s*)\d+',lambda m:m[1]+str(code),source)
    source, b = re.subn(r'(?m)^([ \t]*versionName\s*=\s*)"[^"]+"',lambda m:m[1]+'"'+tag[1:]+'"',source)
    assert a == b == 1
    gradle.write_text(source)
    print("Recovery source", prior, "reserved code", code)
elif sys.argv[1] == "verify":
    tools = Path(sys.argv[2])
    cert = subprocess.check_output([tools/"apksigner","verify","--print-certs",apk],text=True)
    fingerprints = {s.lower() for s in re.findall(r"(?m)^(?:Signer #\d+|V[1-4] Signer(?: #\d+)?):? certificate SHA-256 digest: ([a-fA-F0-9]{64})\s*$",cert)}
    assert fingerprints == {manifest["signerSha256"]}, "Recovery signer mismatch"
    info = subprocess.check_output([tools/"aapt","dump","badging",apk],text=True)
    identity = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'",info)
    assert identity.groups() == (manifest["packageId"],str(code),tag[1:])
    assert int(re.search(r"sdkVersion:'(\d+)'",info)[1]) == old["minSdk"]
    with apk.open("rb") as stream:
        digest = hashlib.file_digest(stream,"sha256").hexdigest()
    asset = dict(manifest["assets"][0],url=manifest["assets"][0]["url"].rsplit("/",1)[0]+"/"+apk.name,
                 size=apk.stat().st_size,sha256=digest)
    manifest["recoveryReserved"] = True
    recovery = dict(manifest,versionCode=code,fromCode=manifest["versionCode"],purpose="recovery",
                    restoreTag=prior,minSdk=old["minSdk"],assets=[asset],title="Restore "+prior)
    Path("recovery-manifest.json").write_text(json.dumps(recovery,indent=2))
    Path("update-manifest.json").write_text(json.dumps(manifest,indent=2))
    print("Verified recovery package",prior,"code",code)
else:
    raise ValueError("Unknown phase")
