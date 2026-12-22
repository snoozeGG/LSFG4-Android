#include "vsync_ticker.hpp"

#include <android/choreographer.h>
#include <android/log.h>
#include <android/looper.h>
#include <dlfcn.h>

#include <atomic>
#include <chrono>
#include <mutex>
#include <thread>

namespace lsfg_android {
namespace {

// Android 13 functions, looked up at run time because the app also runs on older versions.
using VsyncCallback = void (*)(const AChoreographerFrameCallbackData *, void *);
struct Api {
    void (*post)(AChoreographer *, VsyncCallback, void *) = nullptr;
    size_t (*count)(const AChoreographerFrameCallbackData *) = nullptr;
    int64_t (*present)(const AChoreographerFrameCallbackData *, size_t) = nullptr;
    int64_t (*deadline)(const AChoreographerFrameCallbackData *, size_t) = nullptr;
    bool ok() const { return post && count && present && deadline; }
} api;

std::thread thread;
std::atomic<bool> running{false};
std::atomic<ALooper *> looper{nullptr};
std::mutex mu;
VsyncTick tick;
int64_t tickAtNs = 0;
int64_t lastFrameNs = 0;
AChoreographer *choreographer = nullptr;

int64_t nowNs() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
}

void publish(const VsyncTick &t) {
    static std::atomic<int> logged{0};
    if (logged.fetch_add(1) == 5)
        __android_log_print(ANDROID_LOG_INFO, "lsfg-vsync", "period=%.3fms cutoff=%.2fms before present exact=%d",
            t.periodNs / 1e6, t.leadNs / 1e6, (int)t.exact);
    std::lock_guard<std::mutex> lock(mu);
    tick = t;
    tickAtNs = nowNs();
}

void onVsync(const AChoreographerFrameCallbackData *data, void *) {
    if (!running) return;
    api.post(choreographer, onVsync, nullptr);
    const size_t n = api.count(data);
    if (n < 2) return;
    VsyncTick t;
    t.presentNs = api.present(data, 0);
    t.leadNs = t.presentNs - api.deadline(data, 0);
    t.periodNs = (api.present(data, n - 1) - t.presentNs) / static_cast<int64_t>(n - 1);
    t.exact = true;
    if (t.periodNs > 2'000'000 && t.periodNs < 50'000'000 && t.leadNs > 0) publish(t);
}

void onFrame(int64_t frameNs, void *) {
    if (!running) return;
    AChoreographer_postFrameCallback64(choreographer, onFrame, nullptr);
    const int64_t period = frameNs - lastFrameNs;
    lastFrameNs = frameNs;
    if (period < 2'000'000 || period > 50'000'000) return;
    // Older versions don't say when a frame has to be in. One refresh is the usual cutoff.
    static double smooth = 0;
    if (smooth == 0 || period < smooth * 0.7 || period > smooth * 1.5) smooth = static_cast<double>(period);
    smooth += (static_cast<double>(period) - smooth) * 0.05;
    const auto p = static_cast<int64_t>(smooth);
    publish({frameNs + 2 * p, p, p, false});
}

void run() {
    ALooper *l = ALooper_prepare(0);
    looper = l;
    choreographer = AChoreographer_getInstance();
    if (choreographer != nullptr) {
        if (api.ok()) api.post(choreographer, onVsync, nullptr);
        else AChoreographer_postFrameCallback64(choreographer, onFrame, nullptr);
    }
    while (running) ALooper_pollOnce(250, nullptr, nullptr, nullptr);
    looper = nullptr;
}

} // namespace

void startVsyncTicker() {
    if (running.exchange(true)) return;
    if (!api.ok()) {
        if (void *lib = dlopen("libandroid.so", RTLD_NOW)) {
            api.post = reinterpret_cast<decltype(api.post)>(dlsym(lib, "AChoreographer_postVsyncCallback"));
            api.count = reinterpret_cast<decltype(api.count)>(dlsym(lib, "AChoreographerFrameCallbackData_getFrameTimelinesLength"));
            api.present = reinterpret_cast<decltype(api.present)>(dlsym(lib, "AChoreographerFrameCallbackData_getFrameTimelineExpectedPresentationTimeNanos"));
            api.deadline = reinterpret_cast<decltype(api.deadline)>(dlsym(lib, "AChoreographerFrameCallbackData_getFrameTimelineDeadlineNanos"));
        }
    }
    thread = std::thread(run);
}

void stopVsyncTicker() {
    if (!running.exchange(false)) return;
    if (thread.joinable()) thread.join();
    std::lock_guard<std::mutex> lock(mu);
    tick = {};
    tickAtNs = 0;
}

bool latestVsyncTick(VsyncTick &out) {
    std::lock_guard<std::mutex> lock(mu);
    if (tick.periodNs == 0 || nowNs() - tickAtNs > 100'000'000) return false;
    out = tick;
    return true;
}

} // namespace lsfg_android
