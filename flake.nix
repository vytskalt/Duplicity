{
  inputs = {
    nixpkgs.url = "github:NixOS/nixpkgs/nixpkgs-unstable";
  };

  outputs = { nixpkgs, ... }: let
    forAllSystems = function:
      nixpkgs.lib.genAttrs [
        "x86_64-linux"
        "aarch64-linux"
        "aarch64-darwin"
      ] (system:
        function (import nixpkgs {
          inherit system;
          config.allowUnfree = true;
        }));

  in {
    devShells = forAllSystems (pkgs: let
      # allow using android clang from compile_commands.json for lsp
      clangd-android = pkgs.writeShellScriptBin "clangd" ''
        exec ${pkgs.clang-tools}/bin/clangd \
          --query-driver='${pkgs.pkgsCross.aarch64-android-prebuilt.stdenv.cc}/bin/aarch64-unknown-linux-android-clang' \
          "$@"
      '';

      androidComposition = (pkgs.androidenv.override { licenseAccepted = true; }).composeAndroidPackages {
        platformVersions = [ "37.0" "37.1" ];
        buildToolsVersions = [ "36.0.0" ];
      };

      androidSdk = androidComposition.androidsdk;
      androidHome = "${androidSdk}/libexec/android-sdk";
      jdk = pkgs.jdk21;
    in {
      default = pkgs.mkShellNoCC {
        buildInputs = with pkgs; [
          gnumake
          clangd-android
          pkgsCross.aarch64-android-prebuilt.stdenv.cc
          bear

          frida-tools
          typescript
          nodejs

          androidSdk
          jdk
        ];

        ANDROID_HOME = androidHome;
        ANDROID_SDK_ROOT = androidHome;
        JAVA_HOME = jdk.home;
      };
    });
  };
}
