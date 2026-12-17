'use strict';
// 生成 AnimeRepublic.xcodeproj/project.pbxproj（纯 Node，无依赖）
const fs = require('fs');
const path = require('path');

const root = path.resolve(__dirname, '..');
const srcDir = path.join(root, 'AnimeRepublic');
const projDir = path.join(root, 'AnimeRepublic.xcodeproj');

const swiftFiles = fs.readdirSync(srcDir).filter(f => f.endsWith('.swift')).sort();
const resDir = path.join(srcDir, 'Resources');
const resFiles = fs.existsSync(resDir) ? fs.readdirSync(resDir).filter(f => !f.startsWith('.')).sort() : [];
let counter = 0;
const nid = () => (++counter).toString(16).toUpperCase().padStart(24, '0');

const ids = {};
swiftFiles.forEach(f => { ids[f] = { ref: nid(), build: nid() }; });
const resIds = {};
resFiles.forEach(f => { resIds[f] = { ref: nid(), build: nid() }; });

const assetRef = nid(), assetBuild = nid(), plistRef = nid(), productRef = nid();
const grpRoot = nid(), grpSrc = nid(), grpProducts = nid();
const targetId = nid(), projectId = nid();
const phSources = nid(), phFrameworks = nid(), phResources = nid();
const cfgListProj = nid(), cfgListTarget = nid();
const cfgProjDebug = nid(), cfgProjRelease = nid(), cfgTgtDebug = nid(), cfgTgtRelease = nid();

const buildFiles = swiftFiles
  .map(f => `\t\t${ids[f].build} /* ${f} in Sources */ = {isa = PBXBuildFile; fileRef = ${ids[f].ref} /* ${f} */; };`)
  .concat([`\t\t${assetBuild} /* Assets.xcassets in Resources */ = {isa = PBXBuildFile; fileRef = ${assetRef} /* Assets.xcassets */; };`])
  .join('\n');

const swiftRefs = swiftFiles
  .map(f => `\t\t${ids[f].ref} /* ${f} */ = {isa = PBXFileReference; lastKnownFileType = sourcecode.swift; path = ${f}; sourceTree = "<group>"; };`)
  .join('\n');

const sourceSection = swiftFiles.map(f => `\t\t\t\t${ids[f].build} /* ${f} in Sources */,`).join('\n');

const srcChildren = swiftFiles
  .map(f => `\t\t\t\t${ids[f].ref} /* ${f} */,`)
  .concat([`\t\t\t\t${assetRef} /* Assets.xcassets */,`, `\t\t\t\t${plistRef} /* Info.plist */,`])
  .join('\n');

const resBuild = resFiles.map(f => '\t\t' + resIds[f].build + ' /* ' + f + ' in Resources */ = {isa = PBXBuildFile; fileRef = ' + resIds[f].ref + ' /* ' + f + ' */; };').join('\n');
const resRefs = resFiles.map(f => '\t\t' + resIds[f].ref + ' /* ' + f + ' */ = {isa = PBXFileReference; lastKnownFileType = file; path = Resources/' + f + '; sourceTree = "<group>"; };').join('\n');
const resChildren = resFiles.map(f => '\t\t\t\t' + resIds[f].ref + ' /* ' + f + ' */,').join('\n');
const resPhase = resFiles.map(f => '\t\t\t\t' + resIds[f].build + ' /* ' + f + ' in Resources */,').join('\n');
const pbx = `// !$*UTF8*$!
{
\tarchiveVersion = 1;
\tclasses = {
\t};
\tobjectVersion = 56;
\tobjects = {

/* Begin PBXBuildFile section */
${buildFiles}
${resBuild}
/* End PBXBuildFile section */

/* Begin PBXFileReference section */
\t\t${productRef} /* AnimeRepublic.app */ = {isa = PBXFileReference; explicitFileType = wrapper.application; includeInIndex = 0; path = AnimeRepublic.app; sourceTree = BUILT_PRODUCTS_DIR; };
${swiftRefs}
${resRefs}
\t\t${assetRef} /* Assets.xcassets */ = {isa = PBXFileReference; lastKnownFileType = folder.assetcatalog; path = Assets.xcassets; sourceTree = "<group>"; };
\t\t${plistRef} /* Info.plist */ = {isa = PBXFileReference; lastKnownFileType = text.plist.xml; path = Info.plist; sourceTree = "<group>"; };
/* End PBXFileReference section */

/* Begin PBXFrameworksBuildPhase section */
\t\t${phFrameworks} /* Frameworks */ = {
\t\t\tisa = PBXFrameworksBuildPhase;
\t\t\tbuildActionMask = 2147483647;
\t\t\tfiles = (
\t\t\t);
\t\t\trunOnlyForDeploymentPostprocessing = 0;
\t\t};
/* End PBXFrameworksBuildPhase section */

/* Begin PBXGroup section */
\t\t${grpRoot} = {
\t\t\tisa = PBXGroup;
\t\t\tchildren = (
\t\t\t\t${grpSrc} /* AnimeRepublic */,
\t\t\t\t${grpProducts} /* Products */,
\t\t\t);
\t\t\tsourceTree = "<group>";
\t\t};
\t\t${grpSrc} /* AnimeRepublic */ = {
\t\t\tisa = PBXGroup;
\t\t\tchildren = (
${srcChildren}
${resChildren}
\t\t\t);
\t\t\tpath = AnimeRepublic;
\t\t\tsourceTree = "<group>";
\t\t};
\t\t${grpProducts} /* Products */ = {
\t\t\tisa = PBXGroup;
\t\t\tchildren = (
\t\t\t\t${productRef} /* AnimeRepublic.app */,
\t\t\t);
\t\t\tname = Products;
\t\t\tsourceTree = "<group>";
\t\t};
/* End PBXGroup section */

/* Begin PBXNativeTarget section */
\t\t${targetId} /* AnimeRepublic */ = {
\t\t\tisa = PBXNativeTarget;
\t\t\tbuildConfigurationList = ${cfgListTarget} /* Build configuration list for PBXNativeTarget "AnimeRepublic" */;
\t\t\tbuildPhases = (
\t\t\t\t${phSources} /* Sources */,
\t\t\t\t${phFrameworks} /* Frameworks */,
\t\t\t\t${phResources} /* Resources */,
\t\t\t);
\t\t\tbuildRules = (
\t\t\t);
\t\t\tdependencies = (
\t\t\t);
\t\t\tname = AnimeRepublic;
\t\t\tproductName = AnimeRepublic;
\t\t\tproductReference = ${productRef} /* AnimeRepublic.app */;
\t\t\tproductType = "com.apple.product-type.application";
\t\t};
/* End PBXNativeTarget section */

/* Begin PBXProject section */
\t\t${projectId} /* Project object */ = {
\t\t\tisa = PBXProject;
\t\t\tattributes = {
\t\t\t\tBuildIndependentTargetsInParallel = 1;
\t\t\t\tLastSwiftUpdateCheck = 1500;
\t\t\t\tLastUpgradeCheck = 1500;
\t\t\t\tTargetAttributes = {
\t\t\t\t\t${targetId} = {
\t\t\t\t\t\tCreatedOnToolsVersion = 15.0;
\t\t\t\t\t};
\t\t\t\t};
\t\t\t};
\t\t\tbuildConfigurationList = ${cfgListProj} /* Build configuration list for PBXProject "AnimeRepublic" */;
\t\t\tcompatibilityVersion = "Xcode 14.0";
\t\t\tdevelopmentRegion = en;
\t\t\thasScannedForEncodings = 0;
\t\t\tknownRegions = (
\t\t\t\ten,
\t\t\t\tBase,
\t\t\t\t"zh-Hans",
\t\t\t);
\t\t\tmainGroup = ${grpRoot};
\t\t\tproductRefGroup = ${grpProducts} /* Products */;
\t\t\tprojectDirPath = "";
\t\t\tprojectRoot = "";
\t\t\ttargets = (
\t\t\t\t${targetId} /* AnimeRepublic */,
\t\t\t);
\t\t};
/* End PBXProject section */

/* Begin PBXResourcesBuildPhase section */
\t\t${phResources} /* Resources */ = {
\t\t\tisa = PBXResourcesBuildPhase;
\t\t\tbuildActionMask = 2147483647;
\t\t\tfiles = (
\t\t\t\t${assetBuild} /* Assets.xcassets in Resources */,
${resPhase}
\t\t\t);
\t\t\trunOnlyForDeploymentPostprocessing = 0;
\t\t};
/* End PBXResourcesBuildPhase section */

/* Begin PBXSourcesBuildPhase section */
\t\t${phSources} /* Sources */ = {
\t\t\tisa = PBXSourcesBuildPhase;
\t\t\tbuildActionMask = 2147483647;
\t\t\tfiles = (
${sourceSection}
\t\t\t);
\t\t\trunOnlyForDeploymentPostprocessing = 0;
\t\t};
/* End PBXSourcesBuildPhase section */

/* Begin XCBuildConfiguration section */
\t\t${cfgProjDebug} /* Debug */ = {
\t\t\tisa = XCBuildConfiguration;
\t\t\tbuildSettings = {
\t\t\t\tALWAYS_SEARCH_USER_PATHS = NO;
\t\t\t\tCLANG_ANALYZER_NONNULL = YES;
\t\t\t\tCLANG_ENABLE_MODULES = YES;
\t\t\t\tCLANG_ENABLE_OBJC_ARC = YES;
\t\t\t\tCOPY_PHASE_STRIP = NO;
\t\t\t\tDEBUG_INFORMATION_FORMAT = dwarf;
\t\t\t\tENABLE_STRICT_OBJC_MSGSEND = YES;
\t\t\t\tENABLE_TESTABILITY = YES;
\t\t\t\tGCC_C_LANGUAGE_STANDARD = gnu17;
\t\t\t\tGCC_NO_COMMON_BLOCKS = YES;
\t\t\t\tGCC_OPTIMIZATION_LEVEL = 0;
\t\t\t\tGCC_PREPROCESSOR_DEFINITIONS = (
\t\t\t\t\t"DEBUG=1",
\t\t\t\t\t"$(inherited)",
\t\t\t\t);
\t\t\t\tIPHONEOS_DEPLOYMENT_TARGET = 16.0;
\t\t\t\tMTL_ENABLE_DEBUG_INFO = INCLUDE_SOURCE;
\t\t\t\tMTL_FAST_MATH = YES;
\t\t\t\tONLY_ACTIVE_ARCH = YES;
\t\t\t\tSDKROOT = iphoneos;
\t\t\t\tSWIFT_ACTIVE_COMPILATION_CONDITIONS = "DEBUG $(inherited)";
\t\t\t\tSWIFT_OPTIMIZATION_LEVEL = "-Onone";
\t\t\t};
\t\t\tname = Debug;
\t\t};
\t\t${cfgProjRelease} /* Release */ = {
\t\t\tisa = XCBuildConfiguration;
\t\t\tbuildSettings = {
\t\t\t\tALWAYS_SEARCH_USER_PATHS = NO;
\t\t\t\tCLANG_ANALYZER_NONNULL = YES;
\t\t\t\tCLANG_ENABLE_MODULES = YES;
\t\t\t\tCLANG_ENABLE_OBJC_ARC = YES;
\t\t\t\tCOPY_PHASE_STRIP = NO;
\t\t\t\tDEBUG_INFORMATION_FORMAT = "dwarf-with-dsym";
\t\t\t\tENABLE_NS_ASSERTIONS = NO;
\t\t\t\tENABLE_STRICT_OBJC_MSGSEND = YES;
\t\t\t\tGCC_C_LANGUAGE_STANDARD = gnu17;
\t\t\t\tGCC_NO_COMMON_BLOCKS = YES;
\t\t\t\tIPHONEOS_DEPLOYMENT_TARGET = 16.0;
\t\t\t\tMTL_ENABLE_DEBUG_INFO = NO;
\t\t\t\tMTL_FAST_MATH = YES;
\t\t\t\tSDKROOT = iphoneos;
\t\t\t\tSWIFT_COMPILATION_MODE = wholemodule;
\t\t\t\tSWIFT_OPTIMIZATION_LEVEL = "-O";
\t\t\t\tVALIDATE_PRODUCT = YES;
\t\t\t};
\t\t\tname = Release;
\t\t};
\t\t${cfgTgtDebug} /* Debug */ = {
\t\t\tisa = XCBuildConfiguration;
\t\t\tbuildSettings = {
\t\t\t\tASSETCATALOG_COMPILER_APPICON_NAME = AppIcon;
\t\t\t\tASSETCATALOG_COMPILER_GLOBAL_ACCENT_COLOR_NAME = AccentColor;
\t\t\t\tCODE_SIGN_STYLE = Automatic;
\t\t\t\tCURRENT_PROJECT_VERSION = 4;
\t\t\t\tENABLE_PREVIEWS = YES;
\t\t\t\tGENERATE_INFOPLIST_FILE = NO;
\t\t\t\tINFOPLIST_FILE = AnimeRepublic/Info.plist;
\t\t\t\tIPHONEOS_DEPLOYMENT_TARGET = 16.0;
\t\t\t\tLD_RUNPATH_SEARCH_PATHS = (
\t\t\t\t\t"$(inherited)",
\t\t\t\t\t"@executable_path/Frameworks",
\t\t\t\t);
\t\t\t\tMARKETING_VERSION = 1.0.3;
\t\t\t\tPRODUCT_BUNDLE_IDENTIFIER = com.dsh.anime;
\t\t\t\tPRODUCT_NAME = "$(TARGET_NAME)";
\t\t\t\tSUPPORTED_PLATFORMS = "iphoneos iphonesimulator";
\t\t\t\tSWIFT_EMIT_LOC_STRINGS = YES;
\t\t\t\tSWIFT_VERSION = 5.0;
\t\t\t\tTARGETED_DEVICE_FAMILY = "1";
\t\t\t};
\t\t\tname = Debug;
\t\t};
\t\t${cfgTgtRelease} /* Release */ = {
\t\t\tisa = XCBuildConfiguration;
\t\t\tbuildSettings = {
\t\t\t\tASSETCATALOG_COMPILER_APPICON_NAME = AppIcon;
\t\t\t\tASSETCATALOG_COMPILER_GLOBAL_ACCENT_COLOR_NAME = AccentColor;
\t\t\t\tCODE_SIGN_STYLE = Automatic;
\t\t\t\tCURRENT_PROJECT_VERSION = 4;
\t\t\t\tENABLE_PREVIEWS = YES;
\t\t\t\tGENERATE_INFOPLIST_FILE = NO;
\t\t\t\tINFOPLIST_FILE = AnimeRepublic/Info.plist;
\t\t\t\tIPHONEOS_DEPLOYMENT_TARGET = 16.0;
\t\t\t\tLD_RUNPATH_SEARCH_PATHS = (
\t\t\t\t\t"$(inherited)",
\t\t\t\t\t"@executable_path/Frameworks",
\t\t\t\t);
\t\t\t\tMARKETING_VERSION = 1.0.3;
\t\t\t\tPRODUCT_BUNDLE_IDENTIFIER = com.dsh.anime;
\t\t\t\tPRODUCT_NAME = "$(TARGET_NAME)";
\t\t\t\tSUPPORTED_PLATFORMS = "iphoneos iphonesimulator";
\t\t\t\tSWIFT_EMIT_LOC_STRINGS = YES;
\t\t\t\tSWIFT_VERSION = 5.0;
\t\t\t\tTARGETED_DEVICE_FAMILY = "1";
\t\t\t};
\t\t\tname = Release;
\t\t};
/* End XCBuildConfiguration section */

/* Begin XCConfigurationList section */
\t\t${cfgListProj} /* Build configuration list for PBXProject "AnimeRepublic" */ = {
\t\t\tisa = XCConfigurationList;
\t\t\tbuildConfigurations = (
\t\t\t\t${cfgProjDebug} /* Debug */,
\t\t\t\t${cfgProjRelease} /* Release */,
\t\t\t);
\t\t\tdefaultConfigurationIsVisible = 0;
\t\t\tdefaultConfigurationName = Release;
\t\t};
\t\t${cfgListTarget} /* Build configuration list for PBXNativeTarget "AnimeRepublic" */ = {
\t\t\tisa = XCConfigurationList;
\t\t\tbuildConfigurations = (
\t\t\t\t${cfgTgtDebug} /* Debug */,
\t\t\t\t${cfgTgtRelease} /* Release */,
\t\t\t);
\t\t\tdefaultConfigurationIsVisible = 0;
\t\t\tdefaultConfigurationName = Release;
\t\t};
/* End XCConfigurationList section */
\t};
\trootObject = ${projectId} /* Project object */;
}
`;

fs.mkdirSync(projDir, { recursive: true });
fs.writeFileSync(path.join(projDir, 'project.pbxproj'), pbx);
console.log('wrote project.pbxproj with', swiftFiles.length, 'swift files:', swiftFiles.join(', '));
