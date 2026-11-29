LOCAL_PATH:= $(call my-dir)

include $(CLEAR_VARS)

LOCAL_MODULE := libluajit
LOCAL_SRC_FILES := android/$(TARGET_ARCH_ABI)/libluajit.a
LOCAL_EXPORT_C_INCLUDES := ${LOCAL_PATH}/src ${LOCAL_PATH}/android/$(TARGET_ARCH_ABI)
ifeq ($(TARGET_ARCH_ABI),arm64-v8a)
    # The arm64 LuaJIT carries Lovely's luajit.patch, so it needs Lovely
    # (../lovely) linked after it. Lovely only runs when mods are turned on.
    LOCAL_STATIC_LIBRARIES := liblovely
    LOCAL_EXPORT_LDLIBS := -llog -lm
endif

include $(PREBUILT_STATIC_LIBRARY)
