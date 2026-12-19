{
  description = "Zulix development shell and phone install script";

  inputs = {
    nixpkgs.url = "https://channels.nixos.org/nixpkgs-unstable/nixexprs.tar.xz";
    android-nixpkgs = {
      url = "github:tadfisher/android-nixpkgs/stable";
      inputs.nixpkgs.follows = "nixpkgs";
    };
  };

  outputs =
    { nixpkgs, android-nixpkgs, ... }:
    let
      inherit (nixpkgs) lib;

      # The SDK packages follow compileSdk and buildToolsVersion in app/build.gradle.kts.
      gradleFile = builtins.readFile ./app/build.gradle.kts;
      match = regex: builtins.match ".*${regex}.*" gradleFile;
      compileSdk = match ''compileSdk \{ version = release\(([0-9]+)\) \{ minorApiLevel = ([0-9]+) } }'';
      buildTools = builtins.head (match ''buildToolsVersion = "([^"]+)"'');
      platform = lib.concatStringsSep "-" compileSdk;

      systems = lib.intersectLists (builtins.attrNames android-nixpkgs.sdk) lib.systems.flakeExposed;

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

          tools = [
            sdk
            jdk
            gradle
          ];

          install = pkgs.writeShellApplication {
            name = "zulix-install";
            meta.description = "Build the release APK (or take the one given), check its signing key, install it on the phone and start it";
            runtimeInputs = tools ++ [
              pkgs.coreutils
              pkgs.git
              pkgs.gnugrep
            ];
            runtimeEnv = env;
            text = builtins.readFile ./nix/install.sh;
          };
        in
        {
          apps.install = {
            type = "app";
            program = lib.getExe install;
            inherit (install) meta;
          };
          apps.default = {
            type = "app";
            program = lib.getExe install;
            inherit (install) meta;
          };
          devShells.default = pkgs.mkShell {
            packages = tools;
            inherit env;
          };
          formatter = pkgs.nixfmt;
        };

      forAllSystems = output: lib.genAttrs systems (system: (perSystem system).${output});
    in
    {
      apps = forAllSystems "apps";
      devShells = forAllSystems "devShells";
      formatter = forAllSystems "formatter";
    };
}
