# Red Hat UBI 8.10 multi-architecture image, used only for the Linux JNI build and smoke test.
FROM registry.access.redhat.com/ubi8/ubi:8.10@sha256:4d3ec8c2caa9f3ae0fb31926c6d8791158ffb2ff80adb953ab558d6e1405bf0d

RUN dnf -y --setopt=install_weak_deps=False install \
        binutils gcc glibc-devel findutils fontconfig freetype \
        libX11 libXext libXi libXrender libXtst libxcb python3 unzip \
    && dnf clean all \
    && test "$(getconf GNU_LIBC_VERSION)" = 'glibc 2.28'
