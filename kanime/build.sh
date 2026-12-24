#!/usr/bin/env bash
# 一键构建 动漫共和国 未签名 IPA（macOS + Xcode 15/16，无需开发者账号）
set -euo pipefail
cd "$(dirname "$0")"
base64 -d icon.b64 > AnimeRepublic/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png 2>/dev/null || base64 -D -i icon.b64 -o AnimeRepublic/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png
mkdir -p AnimeRepublic/Assets.xcassets/LaunchLogo.imageset && (base64 -d logo.b64 > AnimeRepublic/Assets.xcassets/LaunchLogo.imageset/LaunchLogo.png 2>/dev/null || base64 -D -i logo.b64 -o AnimeRepublic/Assets.xcassets/LaunchLogo.imageset/LaunchLogo.png)

APP="AnimeRepublic"
OUT="AnimeRepublic-unsigned.ipa"
BUILD="build"

rm -rf "$BUILD" "$OUT"
mkdir -p "$BUILD"

echo "==> 编译 (Release, arm64, 不签名)"
# 编译输出落日志；失败时把 error: 行打成 GitHub 标注（日志需管理员权限，标注公开可见）
set +e
xcodebuild \
  -project "$APP.xcodeproj" \
  -scheme "$APP" \
  -configuration Release \
  -destination 'generic/platform=iOS' \
  -derivedDataPath "$BUILD/dd" \
  CODE_SIGNING_ALLOWED=NO \
  CODE_SIGNING_REQUIRED=NO \
  CODE_SIGN_IDENTITY="" \
  CURRENT_PROJECT_VERSION="$(TZ=UTC date +%Y%m%d%H%M)" \
  build 2>&1 | tee "$BUILD/xcodebuild.log"
BUILD_RC=${PIPESTATUS[0]}
set -e
if [ "$BUILD_RC" -ne 0 ]; then
  grep -E "error:" "$BUILD/xcodebuild.log" | head -20 | while IFS= read -r line; do
    echo "::error::$line"
  done
  tail -30 "$BUILD/xcodebuild.log"
  exit "$BUILD_RC"
fi

APP_PATH=$(find "$BUILD/dd" -name "$APP.app" -path "*Release-iphoneos*" | head -1)
if [ ! -d "$APP_PATH" ]; then
  echo "!! 没找到产物 $APP_PATH"
  exit 1
fi

mkdir -p "$BUILD/ipa/Payload"
cp -R "$APP_PATH" "$BUILD/ipa/Payload/"
rm -rf "$BUILD/ipa/Payload/$APP.app/_CodeSignature"

echo "==> 打包"
(cd "$BUILD/ipa" && zip -qry "$(cd ../.. && pwd)/$OUT" Payload)

SIZE=$(du -h "$OUT" | cut -f1)
echo "==> 完成：$(pwd)/$OUT ($SIZE)"
