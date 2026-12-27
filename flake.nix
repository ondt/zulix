{
  description = "Zulix development shell and scripts";

  inputs = {
    nixpkgs.url = "https://channels.nixos.org/nixpkgs-unstable/nixexprs.tar.xz";
    android-nixpkgs = {
      url = "github:tadfisher/android-nixpkgs/stable";
      inputs.nixpkgs.follows = "nixpkgs";
    };
  };

  outputs =
    {
      self,
      nixpkgs,
      android-nixpkgs,
      ...
    }:
    let
      inherit (nixpkgs) lib;

      versions = (lib.importTOML ./gradle/libs.versions.toml).versions;
      buildTools = versions.build-tools;
      platform = builtins.replaceStrings [ "." ] [ "-" ] versions.compile-sdk;

      # Linux only: the scripts need KVM and setsid.
      systems = [ "x86_64-linux" ];

      perSystem =
        system:
        let
          pkgs = nixpkgs.legacyPackages.${system};

          sdk = android-nixpkgs.sdk.${system} (s: [
            s.cmdline-tools-latest
            s.platform-tools
            s."build-tools-${builtins.replaceStrings [ "." ] [ "-" ] buildTools}"
            s."platforms-android-${platform}"
          ]);
          sdkRoot = "${sdk}/share/android-sdk";
          jdk = pkgs.jdk21;
          # flake.lock pins the version. nixpkgs builds Gradle with a newer JDK by default.
          gradle = pkgs.gradle_9.override { java = jdk; };

          env = {
            ANDROID_HOME = sdkRoot;
            JAVA_HOME = jdk.home;
            # AGP's aapt2 from Maven is a generic Linux binary that needs nix-ld on NixOS. The SDK's copy is patched.
            # The second flag hides AGP's warning that the override is experimental.
            GRADLE_OPTS = lib.concatStringsSep " " [
              "-Dorg.gradle.project.android.aapt2FromMavenOverride=${sdkRoot}/build-tools/${buildTools}/aapt2"
              "-Dorg.gradle.project.android.sync.suppressAgpWarnings=UNSUPPORTED_PROJECT_OPTION_USE"
            ];
            BUILD_TOOLS = "${sdkRoot}/build-tools/${buildTools}";
          };

          # nix fmt, and `treefmt --ci` in the check app. Respects .gitignore and .git/info/exclude.
          treefmt = pkgs.treefmt.withConfig {
            runtimeInputs = [
              pkgs.ktlint
              pkgs.nixfmt
              pkgs.git
            ];
            settings = {
              tree-root-cmd = "git rev-parse --show-toplevel";
              on-unmatched = "debug";
              # Style comes from .editorconfig. Exits non-zero on violations it cannot fix.
              formatter.ktlint = {
                command = "ktlint";
                options = [ "--format" ];
                includes = [
                  "*.kt"
                  "*.kts"
                ];
              };
              formatter.nixfmt = {
                command = "nixfmt";
                includes = [ "*.nix" ];
              };
            };
          };

          tools = [
            sdk
            jdk
            gradle
            treefmt
          ];

          # The scripts work on the checkout they start in, not on the flake's store copy.
          script =
            name: description: text:
            pkgs.writeShellApplication {
              inherit name;
              meta.description = description;
              runtimeInputs = tools ++ [
                pkgs.coreutils
                pkgs.gawk
                pkgs.git
                pkgs.gnugrep
                pkgs.gnused
              ];
              runtimeEnv = env;
              text = ''
                # aapt2 and apksigner, which the SDK package leaves off PATH.
                export PATH="$BUILD_TOOLS:$PATH"
                # Gradle fails when a machine's own SDK is in it.
                unset ANDROID_SDK_ROOT
                root=$(git rev-parse --show-toplevel 2>/dev/null) || {
                  echo "Run this from inside the Zulix checkout." >&2
                  exit 1
                }
                ${text}
              '';
            };

          # Unknown when the flake isn't a git checkout. Gradle shortens it (app/build.gradle.kts).
          commit = self.rev or self.dirtyRev or null;

          apk = import ./nix/apk.nix {
            inherit
              lib
              pkgs
              jdk
              gradle
              sdkRoot
              buildTools
              commit
              ;
          };

          # The same app without Google's libraries, as F-Droid wants it.
          fdroidApk = import ./nix/apk.nix {
            inherit
              lib
              pkgs
              jdk
              gradle
              sdkRoot
              buildTools
              commit
              ;
            forFdroid = true;
          };

          # Shared by the debug and release apps: install for the current user, restart, follow the log.
          installAndRun = pkgs.writeShellApplication {
            name = "zulix-install-and-run";
            runtimeInputs = [
              sdk
              jdk
              pkgs.coreutils
              pkgs.gawk
              pkgs.gnugrep
              pkgs.gnused
            ];
            text = ''
              # aapt2 and apksigner, which the SDK package leaves off PATH.
              export PATH="${env.BUILD_TOOLS}:$PATH"
            ''
            + builtins.readFile ./nix/install-and-run.sh;
          };

          # Uses the caller's nix for the check, so it builds with the same nix as everything else.
          merge = pkgs.writeShellApplication {
            name = "zulix-merge";
            meta.description = "Fast-forward main onto a finished branch, bump the given part (minor or patch) of the version only if the release APK's derivation changed, run the check and tag the new version";
            runtimeInputs = [
              pkgs.coreutils
              pkgs.git
              pkgs.gnused
              pkgs.util-linux
            ];
            text = builtins.readFile ./nix/merge.sh;
          };

          # gpg and ssh come from the caller, to match the agent that holds the key.
          signAndPush = pkgs.writeShellApplication {
            name = "zulix-sign-and-push";
            meta.description = "Sign main's unpushed commits and the tags of its versions, then push both (--dry-run only shows what it would do)";
            runtimeInputs = [
              pkgs.coreutils
              pkgs.gawk
              pkgs.git
              pkgs.gnugrep
              pkgs.gnused
              pkgs.util-linux
            ];
            text = builtins.readFile ./nix/sign-and-push.sh;
          };

          release =
            script "zulix-release"
              "Release build (dev.ondt.zulix, dev key), also plain `nix run`: build it like `nix build` (or take the APK given), install it on the phone, start it and follow its log"
              ''
                if [ $# -ge 1 ]; then
                  apk=$(realpath "$1")
                else
                  cd "$root"
                  apk=$(echo "$(nix build "$root#release" --no-link --print-out-paths)"/zulix-*.apk)
                fi
                exec ${lib.getExe installAndRun} "$apk"
              '';

          # Re-signs a sandbox-built APK with the prod key, which never enters the store. It takes the APK from ZULIX_APK
          # and builds none, so the release workflow signs exactly what another job built and checked.
          signRelease = pkgs.writeShellApplication {
            name = "zulix-sign-release";
            meta.description = "Sign the release APK in ZULIX_APK with the prod key, for the release workflow";
            runtimeInputs = [
              jdk
              pkgs.coreutils
              pkgs.git
              pkgs.gnugrep
              pkgs.gnused
            ];
            text = ''
              export PATH="${env.BUILD_TOOLS}:$PATH"
            ''
            + builtins.readFile ./nix/sign-release.sh;
          };

          releaseProd = pkgs.writeShellApplication {
            name = "zulix-release-prod";
            meta.description = "Release build signed with your own key: release-prod -- <key file> (or ZULIX_KEYSTORE and ZULIX_KEYSTORE_PASSWORD), into out/zulix-<version>.apk; installs nothing";
            runtimeEnv = {
              ZULIX_APK = "${apk}/zulix-${apk.version}.apk";
              ZULIX_MAPPING = "${apk}/zulix-${apk.version}-mapping.txt";
              ZULIX_VERSION = apk.version;
            };
            text = ''exec ${lib.getExe signRelease} "$@"'';
          };

          # R8's retrace, for crash reports from a release APK. The mapping comes with the APK.
          retrace = pkgs.writeShellApplication {
            name = "zulix-retrace";
            meta.description = "Turn R8's short names in a crash report back into Zulix's own: retrace <mapping.txt> [report.txt]";
            runtimeInputs = [
              pkgs.coreutils
              pkgs.gnugrep
              pkgs.gnused
            ];
            runtimeEnv.RETRACE = "${sdkRoot}/cmdline-tools/latest/bin/retrace";
            text = builtins.readFile ./nix/retrace.sh;
          };

          # Rewrites deps.json, the lockfile of every Maven artifact the sandboxed Gradle build may download.
          updateGradleDeps =
            script "zulix-update-gradle-deps"
              "Record the Gradle dependencies of the Nix APK build in deps.json; run it after any dependency change"
              ''
                cd "$root"
                ${apk.mitmCache.updateScript}
                # The update script exits 0 even when Gradle fails, so prove the new lockfile with an offline build.
                # The version for F-Droid has some of the same libraries and no others, so one lockfile does for both.
                if ! nix build .#release .#fdroid --no-link; then
                  echo "deps.json is incomplete: the sandboxed build failed with it. See the Gradle output above." >&2
                  exit 1
                fi
              '';

          debug =
            script "zulix-debug"
              "Debug build (dev.ondt.zulix.debug, dev key, no R8, Gradle in the checkout): build it, install it on the phone next to the release one, start it and follow its log"
              ''
                cd "$root"
                gradle -q --console=plain :app:assembleDebug
                exec ${lib.getExe installAndRun} "$root/app/build/outputs/apk/debug/app-debug.apk"
              '';

          # Kept out of the dev shell's SDK, so only the emulator app downloads the system image.
          emulatorSdk = android-nixpkgs.sdk.${system} (s: [
            s.cmdline-tools-latest
            s.platform-tools
            s.emulator
            s."system-images-android-${versions.target-sdk}-0-google-apis-x86-64"
          ]);

          emulator = pkgs.writeShellApplication {
            name = "zulix-emulator";
            meta.description = "Start an emulator (needs KVM), install the debug build on it and follow its log";
            runtimeInputs = [
              emulatorSdk
              debug
              pkgs.coreutils
              pkgs.util-linux
              pkgs.vulkan-tools
            ];
            runtimeEnv = {
              ANDROID_HOME = "${emulatorSdk}/share/android-sdk";
              SYSTEM_IMAGE = "system-images;android-${versions.target-sdk}.0;google_apis;x86_64";
              GLVND_LIB = "${pkgs.libglvnd}/lib";
            };
            text = builtins.readFile ./nix/emulator.sh;
          };

          # Zulip's official container image and the services its compose file defines, pinned by
          # digest and fetched into the store, for the local test server.
          testServerImages = lib.mapAttrs (_: pkgs.dockerTools.pullImage) {
            zulip = {
              imageName = "ghcr.io/zulip/zulip-server";
              imageDigest = "sha256:1c928100b3e7744ab34da01418dbf8529a2403188ad4d7e1c5bc20792cf95fa6";
              hash = "sha256-SzEKCzXxeQ7hdrZQGYFV3gHNFu7hNk7R/+EaF4Dbr7I=";
              finalImageName = "ghcr.io/zulip/zulip-server";
              finalImageTag = "13.5-0";
            };
            database = {
              imageName = "zulip/zulip-postgresql";
              imageDigest = "sha256:e71ba8616fa42cdc1b248f51263d9290c29681cb8c1992eb9b498af0bb656b29";
              hash = "sha256-AJTK3Vacn1vZVWx4E5Q2ALdHGHxCBcVHdsH4CGW9NrA=";
              finalImageName = "zulip/zulip-postgresql";
              finalImageTag = "14";
            };
            memcached = {
              imageName = "memcached";
              imageDigest = "sha256:6cddaa7796e9322de7ca2778b48ed7878c51b6514acaa68773f3282a75c76f32";
              hash = "sha256-ZxHxuXdIg02YgvUsxeZYqqw/byXlbki+gLPkQBIfPlo=";
              finalImageName = "memcached";
              finalImageTag = "1.6.47-alpine";
            };
            rabbitmq = {
              imageName = "rabbitmq";
              imageDigest = "sha256:0b7d3c89232873db9efac8827086e3a886be3a44e5fd44ad6576988458e1925f";
              hash = "sha256-MOCm1p841h1fILH+EWMvT37g6d+tReXQiK2GPkEGS2Y=";
              finalImageName = "rabbitmq";
              finalImageTag = "4.2.9";
            };
            redis = {
              imageName = "redis";
              imageDigest = "sha256:7c001f908c1ff6b7cb87fabf75dce17abea4de0f4a4a1e26d94a43a7c2a4ddb2";
              hash = "sha256-/c3Pe4dqRkv91d74YUorS1+WjZKvdBIZjGGy4QzwV/k=";
              finalImageName = "redis";
              finalImageTag = "8.12.2-alpine";
            };
          };

          # A local throwaway Zulip server with seeded content, to try Zulix against and for the
          # Baseline Profile generator (nix/test-server/test-server.sh). Never part of the build,
          # which stays offline.
          testServer = pkgs.writeShellApplication {
            name = "zulix-test-server";
            meta.description = "Start, stop or check the local throwaway Zulip test server with seeded content";
            runtimeInputs = [
              pkgs.coreutils
              pkgs.curl
              pkgs.gnugrep
              pkgs.podman
              pkgs.python3
            ];
            runtimeEnv = {
              ZULIX_TEST_SERVER_CERT = ./app/src/testServer/res/raw/test_server_cert.pem;
              ZULIX_TEST_SERVER_KEY = ./nix/test-server/server.key;
              ZULIX_TEST_SERVER_SEED = ./nix/test-server/seed.py;
              ZULIX_TEST_SERVER_IMAGES = lib.concatStrings (
                lib.mapAttrsToList (
                  service: image: "${service} ${image.imageName}:${image.imageTag} ${image}\n"
                ) testServerImages
              );
            };
            text = builtins.readFile ./nix/test-server/test-server.sh;
          };

          baselineProfile =
            script "zulix-baseline-profile"
              "Start the local test server with fresh content and a headless emulator of its own (needs KVM), generate the Baseline and Startup Profile on it, then stop the emulator"
              (
                ''
                  export PATH="$PATH:${pkgs.util-linux}/bin"
                  EMULATOR_SDK=${emulatorSdk}/share/android-sdk
                  SYSTEM_IMAGE="system-images;android-${versions.target-sdk}.0;google_apis;x86_64"
                  TEST_SERVER=${lib.getExe testServer}
                ''
                + builtins.readFile ./nix/baseline-profile.sh
              );

          runChecks = script "zulix-run-checks" "What the check app runs in its clean environment" ''
            treefmt --ci
            bash ${./nix}/install-and-run-test.sh
            # script (util-linux) gives the signing test its pseudo-terminal.
            PATH="$PATH:${pkgs.util-linux}/bin" bash ${./nix}/sign-release-test.sh "$root/keystore/dev.keystore"
            cd "$root"
            # "Reset all settings" resets what ChoiceStores opens. These others keep nothing that is a choice, or have a reset of their own.
            if git grep -nE '[pP]referencesDataStore|preferencesStore\(|getSharedPreferences' -- 'app/src/main/*.kt' \
              ':!*/ChoiceStores.kt' ':!*/DebugOptions.kt' ':!*/EmojiPickStore.kt' ':!*/RecentSearches.kt' ':!*/AppStorage.kt' \
              ':!*/StoredFiles.kt'; then
              echo 'Open it through ChoiceStores, or "Reset all settings" would miss it.' >&2
              exit 1
            fi
            gradle -q --console=plain :core:test :app:testDebugUnitTest :app:lint :app:assembleDebug \
              :app:compileDebugAndroidTestKotlin :baselineprofile:compileNonMinifiedReleaseKotlin
          '';

          # Starts from an empty environment, so that no SDK, JDK or Gradle option of the machine changes the result. The
          # last two variables are how Gradle reports its builds to the action that keeps its cache in CI.
          check = pkgs.writeShellApplication {
            name = "zulix-check";
            meta.description = "Run everything that must pass before a merge: formatting, script tests, JVM tests, Android lint and the debug build (nix build makes the release)";
            text = ''
              keep=(LANG=C.UTF-8 PATH=${
                lib.makeBinPath [
                  pkgs.bash
                  pkgs.diffutils
                  pkgs.findutils
                ]
              })
              for name in HOME TERM TMPDIR CI GRADLE_USER_HOME GRADLE_RO_DEP_CACHE RUNNER_TEMP GITHUB_ACTION; do
                if [ -n "''${!name:-}" ]; then keep+=("$name=''${!name}"); fi
              done
              exec ${pkgs.coreutils}/bin/env -i "''${keep[@]}" ${lib.getExe runChecks} "$@"
            '';
          };

          app = drv: {
            type = "app";
            program = lib.getExe drv;
            inherit (drv) meta;
          };
        in
        {
          apps = {
            default = app release;
            release = app release;
            release-prod = app releaseProd;
            debug = app debug;
            check = app check;
            update-gradle-deps = app updateGradleDeps;
            retrace = app retrace;
            merge = app merge;
            sign-and-push = app signAndPush;
            emulator = app emulator;
            test-server = app testServer;
            baseline-profile = app baselineProfile;
          };
          # `nix build` and `nix run` both mean the release build; the debug build only comes from `nix run .#debug`.
          packages = {
            release = apk;
            default = apk;
            fdroid = fdroidApk;
            sign-release = signRelease;
          };
          devShells.default = pkgs.mkShell {
            name = "zulix";
            # zulix-debug is `nix run .#debug` without evaluating the flake again, which costs 1-2 s after every edit.
            packages = tools ++ [ debug ];
            inherit env;
            # Gradle fails when a machine's own SDK is in it.
            shellHook = "unset ANDROID_SDK_ROOT";
          };
          formatter = treefmt;
        };

      forAllSystems = output: lib.genAttrs systems (system: (perSystem system).${output});
    in
    {
      apps = forAllSystems "apps";
      packages = forAllSystems "packages";
      devShells = forAllSystems "devShells";
      formatter = forAllSystems "formatter";
    };
}
