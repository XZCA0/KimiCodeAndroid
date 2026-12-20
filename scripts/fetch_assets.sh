#!/usr/bin/env bash
#
# 下载并内置 Ubuntu rootfs 与 Node.js（arm64）到 app/src/main/assets/
#
# 说明：
#   - 内置资源机制仅针对 arm64 架构（主流手机）；armeabi-v7a / x86_64 首次运行时自动联网下载。
#   - 不运行本脚本也可以直接构建 APK，只是首次启动 App 时需要联网拉取资源。
#   - 运行本脚本后构建出的 APK 自带资源，可离线安装使用。
#
# 用法：
#   bash scripts/fetch_assets.sh
#
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ASSETS_DIR="$ROOT_DIR/app/src/main/assets"

NODE_VERSION="v24.24.0"
UBUNTU_RELEASE="24.04.5"
ARCH="arm64"

mkdir -p "$ASSETS_DIR"

# ---- Node.js ----
NODE_URL="https://npmmirror.com/mirrors/node/${NODE_VERSION}/node-${NODE_VERSION}-linux-${ARCH}.tar.gz"
echo "==> 下载 Node.js ${NODE_VERSION} (${ARCH})"
echo "    ${NODE_URL}"
curl -L --fail --retry 3 -o "${ASSETS_DIR}/node-${ARCH}.bin" "${NODE_URL}"

# ---- Ubuntu rootfs ----
UBUNTU_URL="https://mirrors.aliyun.com/ubuntu-cdimage/ubuntu-base/releases/${UBUNTU_RELEASE}/release/ubuntu-base-${UBUNTU_RELEASE}-base-${ARCH}.tar.gz"
echo "==> 下载 Ubuntu rootfs ${UBUNTU_RELEASE} (${ARCH})"
echo "    ${UBUNTU_URL}"
curl -L --fail --retry 3 -o "${ASSETS_DIR}/ubuntu-base-${ARCH}.bin" "${UBUNTU_URL}"

echo ""
echo "==> 完成，已生成内置资源："
ls -lh "${ASSETS_DIR}"/*.bin
