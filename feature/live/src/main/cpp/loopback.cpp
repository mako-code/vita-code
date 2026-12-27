#include <jni.h>

#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/resource.h>
#include <sys/socket.h>

#include <algorithm>

namespace {

/// The port of a loopback address, or -1 for anything else.
int LoopbackPort(const sockaddr_storage& address) {
  if (address.ss_family == AF_INET) {
    const auto& v4 = reinterpret_cast<const sockaddr_in&>(address);
    return (ntohl(v4.sin_addr.s_addr) >> 24) == 127 ? ntohs(v4.sin_port) : -1;
  }
  if (address.ss_family == AF_INET6) {
    const auto& v6 = reinterpret_cast<const sockaddr_in6&>(address);
    const bool mapped = IN6_IS_ADDR_V4MAPPED(&v6.sin6_addr) && v6.sin6_addr.s6_addr[12] == 127;
    return mapped || IN6_IS_ADDR_LOOPBACK(&v6.sin6_addr) ? ntohs(v6.sin6_port) : -1;
  }
  return -1;
}

}  // namespace

/// Whether this process holds the other end of a loopback connection. Android has no public way to
/// ask who owns a connection, but a socket of our own is among our own file descriptors.
extern "C" JNIEXPORT jboolean JNICALL
Java_dev_mako_vita_code_live_browser_Loopback_ownsPeer(JNIEnv*, jclass, jint peer_port, jint listener_port) {
  rlimit limit{};
  if (getrlimit(RLIMIT_NOFILE, &limit) != 0) return JNI_FALSE;
  const int last = static_cast<int>(std::min<rlim_t>(limit.rlim_cur, 65536));
  for (int fd = 0; fd < last; ++fd) {
    sockaddr_storage local{};
    socklen_t size = sizeof(local);
    if (getsockname(fd, reinterpret_cast<sockaddr*>(&local), &size) != 0) continue;
    if (LoopbackPort(local) != peer_port) continue;
    sockaddr_storage remote{};
    size = sizeof(remote);
    if (getpeername(fd, reinterpret_cast<sockaddr*>(&remote), &size) != 0) continue;
    if (LoopbackPort(remote) == listener_port) return JNI_TRUE;
  }
  return JNI_FALSE;
}
