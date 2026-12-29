# Development key

`dev.keystore` signs the debug and release builds made from this repository. It's public, password included,
so it's only for builds you install yourself. `nix run .#release-prod -- <key file>` signs the release build
with another key.
