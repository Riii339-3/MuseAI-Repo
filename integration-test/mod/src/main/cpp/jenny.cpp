// Compiles every proxy that Jenny generated and calls one.
#include <jenny_fusion_proxies.h>

// Jenny uses FindClass, which searches the class loader of the calling Java class. It therefore has to be
// initialised in a native method of the mod, not in JNI_OnLoad.
int jennyPlayerCount(JNIEnv* e) {
    if (!jenny::initAllProxies(e)) return -1;
    return jenny_proxy::minecraft::server::level::ServerPlayerProxy::getCount(e);
}
