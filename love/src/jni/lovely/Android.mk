# Lovely (https://github.com/ethangreen-dev/lovely-injector, MIT): the Balatro
# mod loader, built as a static library from its crates/liblovely and linked
# into LuaJIT through its luajit.patch (applied to ../LuaJIT-2.1/src). arm64
# only: the armeabi-v7a LuaJIT stays unpatched, so 32-bit devices run without
# mods. Rebuild with tools/build-lovely.sh.
LOCAL_PATH := $(call my-dir)

ifeq ($(TARGET_ARCH_ABI),arm64-v8a)
include $(CLEAR_VARS)
LOCAL_MODULE := liblovely
LOCAL_SRC_FILES := $(TARGET_ARCH_ABI)/liblovely.a
include $(PREBUILT_STATIC_LIBRARY)
endif
