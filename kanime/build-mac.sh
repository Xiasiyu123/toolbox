#!/bin/bash
set -e
cd "$(dirname "$0")"
base64 -d icon.b64 > AnimeRepublic/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png 2>/dev/null || base64 -D -i icon.b64 -o AnimeRepublic/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png
mkdir -p AnimeRepublic/Assets.xcassets/LaunchLogo.imageset && (base64 -d logo.b64 > AnimeRepublic/Assets.xcassets/LaunchLogo.imageset/LaunchLogo.png 2>/dev/null || base64 -D -i logo.b64 -o AnimeRepublic/Assets.xcassets/LaunchLogo.imageset/LaunchLogo.png)
rm -rf build-mac AnimeRepublic-Mac.dmg
# KSPlayer 2.3.4 SeekView.swift 用 #if canImport(AppKit) 判断 macOS，但 Catalyst 也能 import AppKit，
# 导致给 UIView 重复定义 backgroundColor 编译失败；解析依赖后把该判断改成 os(macOS)
xcodebuild -project AnimeRepublic.xcodeproj -scheme AnimeRepublic -derivedDataPath build-mac -resolvePackageDependencies
SEEK="build-mac/SourcePackages/checkouts/KSPlayer/Sources/KSPlayer/Video/SeekView.swift"
if [ -f "$SEEK" ]; then
  sed -i '' 's/#if canImport(AppKit)/#if os(macOS)/' "$SEEK"
  echo "已修补 KSPlayer SeekView.swift (Catalyst)"
fi
# kingslay/FFmpegKit 的 Catalyst 切片是 iOS 式浅层 bundle（Info.plist 在 framework 根目录），
# macOS 平台不用浅层 bundle。Xcode 26 的 Validate 任务无条件创建（swift-build 源码
# ProductPostprocessingTaskProducer.addProductValidationTasks 不看 VALIDATE_PRODUCT），
# 传 VALIDATE_PRODUCT=NO / 改 pbxproj 都跳不过。唯一稳妥修法：编译前把依赖 checkout 里
# maccatalyst 切片的 framework 就地改成深层 Versions 结构，嵌入产物即合规；
# 产物再兜底检查一遍。深层结构同时满足 codesign（浅层会报 unsealed contents）。
deepen_framework() {
  fw="$1"
  if [ -d "$fw" ] && [ -f "$fw/Info.plist" ] && [ ! -d "$fw/Versions" ]; then
    echo "浅层 framework 改深层结构: $fw"
    rm -f "$fw/.DS_Store"
    mkdir -p "$fw/Versions/A"
    for item in "$fw"/*; do
      name=$(basename "$item")
      if [ "$name" = "Versions" ]; then continue; fi
      if [ "$name" = "_CodeSignature" ]; then rm -rf "$item"; continue; fi
      mv "$item" "$fw/Versions/A/$name"
    done
    if [ -f "$fw/Versions/A/Info.plist" ]; then
      mkdir -p "$fw/Versions/A/Resources"
      mv "$fw/Versions/A/Info.plist" "$fw/Versions/A/Resources/Info.plist"
    fi
    ln -s A "$fw/Versions/Current"
    for item in "$fw/Versions/A"/*; do
      name=$(basename "$item")
      ln -s "Versions/Current/$name" "$fw/$name"
    done
  fi
}
# 编译前修 checkout 里的 Catalyst 切片（path 型 binaryTarget，无 checksum 校验）
for fw in build-mac/SourcePackages/checkouts/*/Sources/*.xcframework/*maccatalyst*/*.framework build-mac/SourcePackages/artifacts/*/*/*.xcframework/*maccatalyst*/*.framework; do
  deepen_framework "$fw"
done
xcodebuild -project AnimeRepublic.xcodeproj -scheme AnimeRepublic -configuration Release \
  -destination 'platform=macOS,variant=Mac Catalyst,arch=x86_64' \
  -derivedDataPath build-mac CODE_SIGNING_ALLOWED=NO CURRENT_PROJECT_VERSION="$(TZ=UTC date +%Y%m%d%H%M)" IPHONEOS_DEPLOYMENT_TARGET=17.0 MACOSX_DEPLOYMENT_TARGET=14.0 build
APP=$(find build-mac -name "AnimeRepublic.app" -path "*Release-maccatalyst*" | head -1)
echo "APP: $APP"
# 兜底：产物里若仍有浅层 framework（其他来源），同样改深层
for fw in "$APP/Contents/Frameworks/"*.framework; do
  deepen_framework "$fw"
done
# 由内向外 ad-hoc 签名：先嵌套 framework/dylib，最后签 App 本体，并严格验证
for fw in "$APP/Contents/Frameworks/"*.framework; do
  if [ -d "$fw" ]; then codesign --force --sign - "$fw"; fi
done
for dylib in "$APP/Contents/Frameworks/"*.dylib; do
  if [ -f "$dylib" ]; then codesign --force --sign - "$dylib"; fi
done
codesign --force --sign - "$APP"
codesign --verify --deep --strict --verbose=2 "$APP"
mkdir -p dmg-staging && rm -rf dmg-staging/* && cp -R "$APP" dmg-staging/
ln -s /Applications dmg-staging/Applications
hdiutil create -volname "AnimeRepublic" -srcfolder dmg-staging -ov -format UDZO AnimeRepublic-Mac.dmg
echo "完成: $(pwd)/AnimeRepublic-Mac.dmg"
