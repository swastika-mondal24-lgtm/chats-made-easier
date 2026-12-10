#!/usr/bin/env sh
# Installs a git pre-commit hook that runs the privacy guard on staged files.
# Run once after cloning:  sh tools/privacy_guard/install_hook.sh
#
# A hook only runs on your machine and can be skipped with --no-verify,
# so CI runs the same guard on every pull request as the real gate.
set -eu
root="$(git rev-parse --show-toplevel)"
hook="$root/.git/hooks/pre-commit"
cat > "$hook" <<'HOOK'
#!/usr/bin/env sh
exec python3 "$(git rev-parse --show-toplevel)/tools/privacy_guard/guard.py" staged
HOOK
chmod +x "$hook"
echo "Installed privacy guard pre-commit hook at $hook"
