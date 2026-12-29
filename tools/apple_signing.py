"""Local Apple Development signing. Never create a key, change ACLs or enroll an account."""
import re
import subprocess

APP_ID = "io.github.hshevin.pinleaf"


def signing_request(root, requested=None, ad_hoc=False):
    """Resolve the project-local signing preference without accessing the keychain."""
    if ad_hoc:
        return None
    try:
        properties = (root / "local.properties").read_text(encoding="utf-8-sig")
    except FileNotFoundError:
        return requested
    pins = re.findall(r"^[ \t]*pinleaf\.appleDevelopmentIdentity[ \t]*=(.*)$", properties, re.M)
    if not pins:
        return requested
    fingerprint = pins[0].strip().upper()
    if len(pins) != 1 or not re.fullmatch(r"[0-9A-F]{40}", fingerprint):
        raise SystemExit("Expected one 40-digit pinleaf.appleDevelopmentIdentity in local.properties.")
    if requested not in (None, "auto") and requested.upper() != fingerprint:
        raise SystemExit("Requested certificate differs from the local Pinleaf signing identity.")
    return fingerprint


def matches(bundle, fingerprint):
    # Match the exact certificate, even if several Xcode identities have the same common name.
    requirement = f'identifier "{APP_ID}" and anchor apple generic and certificate leaf = H"{fingerprint}"'
    return subprocess.run(["xcrun", "codesign", "--verify", "--strict", "-R=" + requirement, bundle],
                          stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0


def development_identity(request, previous):
    listing = subprocess.check_output(["security", "find-identity", "-v", "-p", "codesigning"], text=True)
    choices = set(re.findall(r'^\s*\d+\)\s+([0-9A-F]{40})\s+"Apple Development:', listing, re.M))
    if request != "auto":
        if request.upper() not in choices:
            raise SystemExit("Supply the SHA-1 of a valid Apple Development signing identity.")
        choices = {request.upper()}
    if previous.exists():
        if previous.is_symlink() or not previous.is_dir():
            raise SystemExit("Unexpected development bundle path.")
        choices = {item for item in choices if matches(previous, item)}
        if not choices:
            raise SystemExit("Cannot reuse the existing Pinleaf certificate. The previous app was kept. "
                             "To deliberately switch certificates, move the development bundle aside first.")
    if len(choices) != 1:
        raise SystemExit("Choose one Apple Development identity with --apple-development SHA1. "
                         "List available identities with: security find-identity -v -p codesigning")
    return choices.pop()


def verify_development(bundle, identity=None):
    requirement = f'identifier "{APP_ID}" and anchor apple generic'
    subprocess.run(["xcrun", "codesign", "--verify", "--deep", "--strict", "-R=" + requirement, bundle],
                   check=True)
    details = subprocess.check_output(["xcrun", "codesign", "-dv", "--verbose=4", bundle],
                                      stderr=subprocess.STDOUT, text=True)
    if (f"Identifier={APP_ID}" not in details.splitlines() or
            not re.search(r"^Authority=Apple Development:", details, re.M) or
            not re.search(r"^TeamIdentifier=[A-Z0-9]{10}$", details, re.M)):
        raise SystemExit("Expected an Apple Development signature with a team ID for Pinleaf.")
    if identity not in (None, "auto") and not matches(bundle, identity):
        raise SystemExit("Pinleaf was signed with an unexpected development certificate.")
