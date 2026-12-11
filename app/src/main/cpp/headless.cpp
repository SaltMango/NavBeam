#include <android/bitmap.h>
#include <EGL/egl.h>
#include <jni.h>
#include <mbgl/gfx/backend_scope.hpp>
#include <mbgl/gfx/headless_frontend.hpp>
#include <mbgl/map/map.hpp>
#include <mbgl/map/map_observer.hpp>
#include <mbgl/map/map_options.hpp>
#include <mbgl/storage/resource_options.hpp>
#include <mbgl/style/conversion/geojson.hpp>
#include <mbgl/style/sources/geojson_source.hpp>
#include <mbgl/style/style.hpp>
#include <mbgl/util/run_loop.hpp>

#include <atomic>
#include <cstring>
#include <stdexcept>
#include <string>

namespace {
using namespace mbgl;

void throwJava(JNIEnv* env, const char* className, const char* message) {
    if (!env || env->ExceptionCheck()) return;
    jclass cls = env->FindClass(className);
    if (cls) {
        env->ThrowNew(cls, message);
        env->DeleteLocalRef(cls);
    }
}

struct CallbackRef {
    JavaVM* vm{nullptr};
    jobject target{nullptr};
    jmethodID ready{nullptr};
    std::atomic<bool> closing{false};

    CallbackRef(JNIEnv* env, jobject owner) {
        if (!env || !owner) {
            throw std::invalid_argument("NativeMapSession owner must not be null");
        }
        if (env->GetJavaVM(&vm) != JNI_OK || !vm) {
            throw std::runtime_error("Could not resolve JavaVM");
        }
        jclass cls = env->GetObjectClass(owner);
        if (!cls || env->ExceptionCheck()) {
            if (cls) env->DeleteLocalRef(cls);
            throw std::runtime_error("Could not resolve NativeMapSession class");
        }
        ready = env->GetMethodID(cls, "onNativeResult", "(Z)V");
        env->DeleteLocalRef(cls);
        if (!ready || env->ExceptionCheck()) {
            throw std::runtime_error("Could not resolve onNativeResult(Z)V");
        }
        target = env->NewGlobalRef(owner);
        if (!target) {
            throw std::runtime_error("Could not allocate global reference for NativeMapSession");
        }
    }

    ~CallbackRef() {
        if (vm && target) {
            JNIEnv* env = nullptr;
            if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_OK && env) {
                env->DeleteGlobalRef(target);
            }
            target = nullptr;
        }
    }

    void notify(bool success) const {
        if (closing.load(std::memory_order_acquire) || !vm || !target || !ready) return;
        JNIEnv* env = nullptr;
        if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK || !env) return;
        if (env->ExceptionCheck()) return;
        env->CallVoidMethod(target, ready, static_cast<jboolean>(success));
    }
};

// The HandlerThread drives this ALooper even with every Activity stopped.
// Declare CallbackRef first so C++ destroys Map, HeadlessFrontend, and RunLoop
// before deleting the JNI global reference if Map cancels an in-flight render.
struct Session {
    CallbackRef callback;
    util::RunLoop loop{util::RunLoop::Type::Default};
    HeadlessFrontend frontend;
    Map map;
    PremultipliedImage image;

    Session(JNIEnv* env, jobject owner, Size size)
        : callback(env, owner),
          frontend(size, 1.0f),
          map(frontend, MapObserver::nullObserver(),
              MapOptions().withMapMode(MapMode::Static).withSize(size).withPixelRatio(1),
              ResourceOptions().withCachePath(":memory:")) {
        // Open EGL inside the JNI exception boundary, before the looper renders.
        gfx::BackendScope scope{*frontend.getBackend()};
    }

    ~Session() {
        callback.closing.store(true, std::memory_order_release);
    }

    void render(JNIEnv* env, jstring json, jstring routeJson, const jdouble* c) {
        if (json) {
            const char* text = env->GetStringUTFChars(json, nullptr);
            if (!text) {
                throw std::runtime_error("Out of memory reading style JSON");
            }
            std::string style(text);
            env->ReleaseStringUTFChars(json, text);
            map.getStyle().loadJSON(style);
        } else if (routeJson) {
            const char* text = env->GetStringUTFChars(routeJson, nullptr);
            if (!text) {
                throw std::runtime_error("Out of memory reading route GeoJSON");
            }
            std::string geojson(text);
            env->ReleaseStringUTFChars(routeJson, text);
            if (auto* src = map.getStyle().getSource("route"); src && src->is<style::GeoJSONSource>()) {
                style::conversion::Error error;
                if (auto parsed = style::conversion::parseGeoJSON(geojson, error)) {
                    src->as<style::GeoJSONSource>()->setGeoJSON(*parsed);
                }
            }
        }
        CameraOptions camera;
        camera.withCenter(LatLng(c[0], c[1])).withZoom(c[2]).withBearing(c[3]).withPitch(c[4]);
        map.jumpTo(camera);
        if (c[5] != 0 || c[6] != 0) map.moveBy({-c[5], -c[6]});
        map.renderStill([this](const std::exception_ptr& error) {
            if (callback.closing.load(std::memory_order_acquire)) return;
            bool success = false;
            if (!error) {
                try {
                    gfx::BackendScope guard{*frontend.getBackend()};
                    image = frontend.readStillImage();
                    success = image.valid();
                } catch (const std::exception&) {
                    // The owner reports a failed frame and keeps the last usable image.
                }
            }
            callback.notify(success);
        });
    }
};

void fail(JNIEnv* env, const std::exception& e) {
    throwJava(env, "java/lang/IllegalStateException", e.what());
}
} // namespace

#define ENTRY(name) Java_io_github_saltmango_navbeam_system_osm_NativeMapSession_##name

extern "C" JNIEXPORT jlong JNICALL ENTRY(open)(JNIEnv* env, jobject owner, jint width, jint height) {
    if (!owner || width <= 0 || height <= 0 || width > 8192 || height > 8192) {
        throwJava(env, "java/lang/IllegalArgumentException", "Invalid dash map dimensions");
        return 0;
    }
    try {
        return reinterpret_cast<jlong>(new Session(env, owner, {static_cast<uint32_t>(width), static_cast<uint32_t>(height)}));
    } catch (const std::exception& e) { fail(env, e); return 0; }
}

extern "C" JNIEXPORT void JNICALL ENTRY(render)(JNIEnv* env, jobject, jlong ptr, jstring style, jstring routeGeoJson, jdoubleArray params) {
    if (ptr == 0 || !params) {
        throwJava(env, "java/lang/IllegalArgumentException", "Invalid dash render arguments");
        return;
    }
    if (env->GetArrayLength(params) < 7) {
        throwJava(env, "java/lang/IllegalArgumentException", "Camera parameter array too short");
        return;
    }
    try {
        jdouble camera[7];
        env->GetDoubleArrayRegion(params, 0, 7, camera);
        if (!env->ExceptionCheck()) reinterpret_cast<Session*>(ptr)->render(env, style, routeGeoJson, camera);
    } catch (const std::exception& e) { fail(env, e); }
}

extern "C" JNIEXPORT void JNICALL ENTRY(readPixels)(JNIEnv* env, jobject, jlong ptr, jobject bitmap) {
    if (ptr == 0 || !bitmap) {
        throwJava(env, "java/lang/IllegalArgumentException", "Invalid dash pixel buffer arguments");
        return;
    }
    auto& image = reinterpret_cast<Session*>(ptr)->image;
    if (!image.valid() || !image.data) {
        throwJava(env, "java/lang/IllegalStateException", "No rendered dash image available");
        return;
    }
    AndroidBitmapInfo info{};
    void* dst = nullptr;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        info.width != image.size.width || info.height != image.size.height ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        AndroidBitmap_lockPixels(env, bitmap, &dst) != ANDROID_BITMAP_RESULT_SUCCESS) {
        throwJava(env, "java/lang/IllegalStateException", "Invalid dash pixel buffer");
        return;
    }
    const size_t rowBytes = static_cast<size_t>(info.width) * 4;
    if (info.stride == rowBytes) {
        std::memcpy(dst, image.data.get(), static_cast<size_t>(info.height) * rowBytes);
    } else {
        for (size_t y = 0; y < info.height; ++y) {
            std::memcpy(static_cast<uint8_t*>(dst) + y * info.stride,
                        image.data.get() + y * rowBytes, rowBytes);
        }
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    image = {};
}

extern "C" JNIEXPORT void JNICALL ENTRY(project)(JNIEnv* env, jobject, jlong ptr, jdouble lat, jdouble lng, jfloatArray xy) {
    if (ptr == 0 || !xy) {
        throwJava(env, "java/lang/IllegalArgumentException", "Invalid dash projection arguments");
        return;
    }
    if (env->GetArrayLength(xy) < 2) {
        throwJava(env, "java/lang/IllegalArgumentException", "Projection output array too short");
        return;
    }
    try {
        auto point = reinterpret_cast<Session*>(ptr)->map.pixelForLatLng({lat, lng});
        jfloat coords[] = {static_cast<float>(point.x), static_cast<float>(point.y)};
        env->SetFloatArrayRegion(xy, 0, 2, coords);
    } catch (const std::exception& e) { fail(env, e); }
}

extern "C" JNIEXPORT void JNICALL ENTRY(closeNative)(JNIEnv*, jobject, jlong ptr) {
    if (ptr != 0) {
        delete reinterpret_cast<Session*>(ptr);
    }
    eglReleaseThread();
}
