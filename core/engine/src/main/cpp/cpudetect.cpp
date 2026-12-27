#include <jni.h>
#include <cstdint>

#if defined(__aarch64__)
#include <sys/auxv.h>

#ifndef AT_HWCAP
#define AT_HWCAP 16
#endif
#ifndef AT_HWCAP2
#define AT_HWCAP2 26
#endif
#ifndef HWCAP_ASIMDDP
#define HWCAP_ASIMDDP (1UL << 20)
#endif
#ifndef HWCAP2_I8MM
#define HWCAP2_I8MM (1UL << 13)
#endif
#endif

// Bit 0: ASIMDDP (FEAT_DotProd), Bit 1: I8MM (FEAT_I8MM).
extern "C" JNIEXPORT jint JNICALL
Java_ru_chezok_catchess_core_engine_CpuFeaturesNative_readArm64FeatureMask(
    JNIEnv* env,
    jobject thiz
) {
    (void)env;
    (void)thiz;
#if defined(__aarch64__)
    const unsigned long hwcap = getauxval(AT_HWCAP);
    const unsigned long hwcap2 = getauxval(AT_HWCAP2);
    jint mask = 0;
    if ((hwcap & HWCAP_ASIMDDP) != 0UL) {
        mask |= 1;
    }
    if ((hwcap2 & HWCAP2_I8MM) != 0UL) {
        mask |= 2;
    }
    return mask;
#else
    return 0;
#endif
}
