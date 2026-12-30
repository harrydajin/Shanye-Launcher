package com.example.carlauncher.baidu;

import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import com.baidu.naviauto.imaplbs.IEventListener;
import com.baidu.naviauto.imaplbs.IMapAutoAPIService;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 百度地图汽车版 LBSApiService 桥接进程。
 *
 * 必须在 UID 1000(system) 下运行，才能通过 LbsPackageValidator 的 UID 校验。
 * 进程由桌面以 root 身份 su 1000 拉起，通过隐藏的
 * ActivityManager.peekService() 拿到桌面 bindService 保活的 LBSApiService Binder，
 * 完成 AIDL 握手后把红绿灯 / 路况 / 剩余信息转成带 BP| 前缀的 JSON 行输出到 stdout。
 *
 * 本文件单独编译成 dex 放在桌面的 assets/baidu_bridge.dex，不依赖桌面 APK。
 */
public class BaiduBridgeMain {
    private static final String TAG = "BaiduBridge";
    private static final String BAIDU_PKG = "com.baidu.naviauto";
    private static final String SERVICE_ACTION = "com.baidu.naviauto.imaplbs.lbsservice";
    private static final String CALLER_PACKAGE = "com.example.carlauncher";
    private static final String IV = "7777889654578967";
    private static final String PREFIX = "BP|";

    private static final String F_TRAFFIC = "add_traffic_info_change_listener";
    private static final String F_ROAD = "add_on_road_condition_change_listener";
    private static final String F_APP_ROAD = "add_app_road_condition_change_listener";
    private static final String F_REMAIN = "add_on_remain_info_change_listener";
    private static final String F_NAVI = "add_on_navi_status_change_listener";

    private static final String[] LISTENERS = {
            F_TRAFFIC, F_ROAD, F_APP_ROAD, F_REMAIN, F_NAVI
    };

    private static final Object SEND_LOCK = new Object();
    private static final Object OUT_LOCK = new Object();
    private static final AtomicInteger SEQ = new AtomicInteger(100);

    private static PrintStream sOut;
    private static Handler sMainHandler;
    private static Method sPeekService;
    private static Object sActivityManager;

    private static volatile IMapAutoAPIService sService;
    private static volatile IBinder sBinder;
    private static volatile String sKey;
    private static volatile IEventListener sListener;
    private static volatile boolean sClosing = false;
    private static volatile String sLastStatus = "";
    private static volatile boolean sNaviActive = false;
    private static volatile long sLastRemainEventElapsed = 0L;
    private static volatile long sLastRoadQueryElapsed = 0L;
    private static volatile int sParentPid = -1;

    private static void log(String msg) {
        try {
            Log.i(TAG, msg);
        } catch (Throwable ignored) {
        }
    }

    private static void emit(JSONObject obj) {
        synchronized (OUT_LOCK) {
            try {
                if (sOut == null) {
                    sOut = new PrintStream(new FileOutputStream(FileDescriptor.out), true, "UTF-8");
                }
                sOut.println(PREFIX + obj.toString());
                sOut.flush();
            } catch (Throwable t) {
                // 桌面进程已经退出或管道关闭，helper 跟着退出，避免留下孤儿进程
                sClosing = true;
            }
        }
    }

    private static void emitStatus(String status) {
        if (status.equals(sLastStatus)) return;
        sLastStatus = status;
        try {
            JSONObject o = new JSONObject();
            o.put("t", "status");
            o.put("s", status);
            emit(o);
            log("status=" + status);
        } catch (Throwable t) {
            log("emitStatus failed: " + t);
        }
    }

    private static void emitNavi(boolean active) {
        try {
            JSONObject o = new JSONObject();
            o.put("t", "navi");
            o.put("active", active);
            emit(o);
            log("navi=" + active);
        } catch (Throwable t) {
            log("emitNavi failed: " + t);
        }
    }

    private static void emitEvent(String function, String result) {
        if (function == null || function.isEmpty()) return;
        try {
            JSONObject o = new JSONObject();
            o.put("t", "event");
            o.put("f", function);
            if (result == null) {
                o.put("r", JSONObject.NULL);
            } else {
                o.put("r", result);
            }
            emit(o);
        } catch (Throwable t) {
            log("emitEvent failed: " + t);
        }
    }

    private static String encrypt(String plain, String keyB64) throws Exception {
        byte[] keyBytes = Base64.decode(keyB64, Base64.DEFAULT);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"),
                new IvParameterSpec(IV.getBytes(StandardCharsets.UTF_8)));
        return Base64.encodeToString(cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
    }

    private static String decrypt(String data, String keyB64) throws Exception {
        byte[] keyBytes = Base64.decode(keyB64, Base64.DEFAULT);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"),
                new IvParameterSpec(IV.getBytes(StandardCharsets.UTF_8)));
        return new String(cipher.doFinal(Base64.decode(data, Base64.DEFAULT)), StandardCharsets.UTF_8);
    }

    private static String decodePayload(String raw, String keyB64) {
        if (raw == null) return null;
        String t = raw.trim();
        if (t.isEmpty()) return "";
        if (t.startsWith("{") || t.startsWith("[")) return t;
        if (keyB64 == null || keyB64.isEmpty()) return t;
        try {
            return decrypt(t, keyB64);
        } catch (Throwable e) {
            log("decrypt failed: " + e);
            return null;
        }
    }

    private static String request(String function, int flag, String data) {
        synchronized (SEND_LOCK) {
            IMapAutoAPIService svc = sService;
            String key = sKey;
            if (svc == null) return null;
            try {
                JSONObject req = new JSONObject();
                req.put("function", function);
                req.put("requestId", SEQ.getAndIncrement());
                req.put("flag", flag);
                req.put("pid", String.valueOf(Process.myPid()));
                if (data != null) req.put("data", data);
                String plain = req.toString();
                String wire = (key == null || key.isEmpty()) ? plain : encrypt(plain, key);
                String resp = svc.send(wire);
                if (resp == null) return null;
                String trimmed = resp.trim();
                if (key == null || key.isEmpty() || trimmed.startsWith("{") || trimmed.startsWith("[")) {
                    return resp;
                }
                return decrypt(trimmed, key);
            } catch (Throwable t) {
                log("request " + function + " failed: " + t);
                return null;
            }
        }
    }

    private static JSONObject parseJson(String text) {
        if (text == null) return null;
        String t = text.trim();
        if (!t.startsWith("{")) return null;
        try {
            return new JSONObject(t);
        } catch (Throwable e) {
            return null;
        }
    }

    private static boolean isSuccess(JSONObject resp) {
        if (resp == null) return false;
        if (!resp.has("errorCode")) return true;
        return resp.optInt("errorCode", 0) == 0;
    }

    private static String resultOf(JSONObject resp) {
        if (resp == null || !resp.has("result")) return null;
        Object r = resp.opt("result");
        if (r == null || r == JSONObject.NULL) return null;
        if (r instanceof String) return (String) r;
        return r.toString();
    }

    private static Boolean queryBool(String function) {
        JSONObject resp = parseJson(request(function, 0, null));
        if (!isSuccess(resp)) return null;
        String r = resultOf(resp);
        if (r == null) return null;
        String s = r.trim().toLowerCase();
        if ("true".equals(s) || "1".equals(s)) return Boolean.TRUE;
        if ("false".equals(s) || "0".equals(s)) return Boolean.FALSE;
        return null;
    }

    private static void queryAndEmit(String function) {
        JSONObject resp = parseJson(request(function, 0, null));
        if (!isSuccess(resp)) return;
        String r = resultOf(resp);
        if (r != null) emitEvent(function, r);
    }

    private static IBinder peekBinder() {
        try {
            if (sActivityManager == null || sPeekService == null) {
                Class<?> amClass = Class.forName("android.app.ActivityManager");
                Method getService = amClass.getDeclaredMethod("getService");
                getService.setAccessible(true);
                Object am = getService.invoke(null);
                Method peek = am.getClass().getMethod("peekService", Intent.class, String.class, String.class);
                sActivityManager = am;
                sPeekService = peek;
            }
            Intent intent = new Intent(SERVICE_ACTION);
            intent.setPackage(BAIDU_PKG);
            Object binder = sPeekService.invoke(sActivityManager, intent, null, CALLER_PACKAGE);
            if (binder instanceof IBinder) return (IBinder) binder;
            return null;
        } catch (Throwable t) {
            log("peekService failed: " + t);
            return null;
        }
    }

    private static boolean isPermissionFailure(Throwable t) {
        String msg = String.valueOf(t).toLowerCase();
        return t instanceof SecurityException
                || msg.contains("permission")
                || msg.contains("denied")
                || msg.contains("security")
                || msg.contains("signature")
                || msg.contains("not allowed");
    }

    private static void disconnect(String reason) {
        log("disconnect: " + reason);
        IMapAutoAPIService svc = sService;
        sService = null;
        sBinder = null;
        sKey = null;
        sListener = null;
        sNaviActive = false;
        sLastRemainEventElapsed = 0L;
        sLastRoadQueryElapsed = 0L;
        sLastStatus = "";
        if (svc != null) {
            try {
                svc.removeSDKEventListener(String.valueOf(Process.myPid()));
            } catch (Throwable ignored) {
            }
        }
        emitStatus("connecting");
    }

    /** 建立连接并注册监听。失败时返回 false，由主循环重试。 */
    private static boolean setup(IBinder binder) {
        IMapAutoAPIService svc = IMapAutoAPIService.Stub.asInterface(binder);
        if (svc == null) return false;
        String key;
        try {
            // 握手请求不加密，直接发固定字符串
            key = svc.send("on_sync_connect_state");
        } catch (Throwable t) {
            log("handshake failed: " + t);
            emitStatus(isPermissionFailure(t) ? "denied" : "service_unavailable");
            sleep(1500);
            return false;
        }
        if (key == null || key.trim().isEmpty()) {
            emitStatus("service_unavailable");
            sleep(1500);
            return false;
        }
        String pid = String.valueOf(Process.myPid());
        try {
            IEventListener listener = new IEventListener.Stub() {
                @Override
                public void onEvent(String str) {
                    handleIncomingEvent(str);
                }
            };
            sBinder = binder;
            sKey = key.trim();
            sService = svc;
            sListener = listener;
            svc.setSDKEventListener(listener, pid);
        } catch (Throwable t) {
            log("register listener failed: " + t);
            sService = null;
            sBinder = null;
            sKey = null;
            sListener = null;
            emitStatus(isPermissionFailure(t) ? "denied" : "service_unavailable");
            sleep(1500);
            return false;
        }

        // 先告诉桌面已连接，再注册业务监听，避免首批回调早于 connected 到达
        sLastStatus = "";
        emitStatus("connected");

        for (String fn : LISTENERS) {
            JSONObject resp = parseJson(request(fn, 1, null));
            if (fn.equals(F_TRAFFIC) || fn.equals(F_ROAD)) {
                if (resp != null && !isSuccess(resp)) {
                    log("listener rejected " + fn + " -> " + resp);
                    disconnect("listener_unsupported");
                    emitStatus("unsupported");
                    return false;
                }
            }
        }

        // 注册监听不会补发当前状态，主动查一次
        Boolean inNavi = queryBool("is_in_navi");
        boolean active = inNavi != null && inNavi;
        sNaviActive = active;
        emitNavi(active);
        if (active) {
            queryAndEmit("get_remain_info");
            queryAndEmit("get_ahead_traffic_light_text");
            queryAndEmit("get_ahead_road_condition_text");
            sLastRemainEventElapsed = SystemClock.elapsedRealtime();
            sLastRoadQueryElapsed = sLastRemainEventElapsed;
        }
        return true;
    }

    private static void handleIncomingEvent(String raw) {
        try {
            String payload = decodePayload(raw, sKey);
            JSONObject obj = parseJson(payload);
            if (obj == null) return;
            String fn = obj.optString("function", "");
            if (fn.isEmpty()) return;
            // 请求响应也有 function，但 requestId 非 0；SDK 回调事件 requestId 为 0
            if (obj.has("requestId") && obj.optInt("requestId", 0) != 0) return;
            if (obj.has("errorCode") && obj.optInt("errorCode", 0) != 0) return;
            String result = resultOf(obj);
            if (result == null) return;
            if (F_REMAIN.equals(fn)) {
                sLastRemainEventElapsed = SystemClock.elapsedRealtime();
            }
            if (F_NAVI.equals(fn)) {
                // 导航状态以 is_in_navi 轮询为准，这里不重复发
                return;
            }
            emitEvent(fn, result);
        } catch (Throwable t) {
            log("handleIncomingEvent failed: " + t);
        }
    }

    private static int readParentPid() {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream("/proc/self/stat"), StandardCharsets.UTF_8));
            try {
                String line = r.readLine();
                if (line == null) return -1;
                int close = line.lastIndexOf(')');
                if (close < 0) return -1;
                String rest = line.substring(close + 2).trim();
                String[] parts = rest.split("\\s+");
                if (parts.length >= 2) return Integer.parseInt(parts[1]);
            } finally {
                r.close();
            }
        } catch (Throwable t) {
            return -1;
        }
        return -1;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static void connectLoop() {
        int waitTicks = 0;
        sParentPid = readParentPid();
        while (!sClosing) {
            if (sParentPid > 1 && readParentPid() != sParentPid) {
                log("parent process changed, exiting");
                sClosing = true;
                break;
            }
            if (sService == null) {
                waitTicks++;
                IBinder binder = peekBinder();
                if (binder == null) {
                    if (waitTicks == 1) emitStatus("connecting");
                    if (waitTicks >= 8) emitStatus("service_unavailable");
                    sleep(1000);
                    continue;
                }
                if (binder.isBinderAlive()) {
                    if (setup(binder)) {
                        waitTicks = 0;
                        continue;
                    }
                }
                sleep(1000);
                continue;
            }

            IBinder binder = sBinder;
            if (binder == null || !binder.isBinderAlive()) {
                disconnect("binder dead");
                sleep(1000);
                continue;
            }

            long now = SystemClock.elapsedRealtime();
            // 轮询导航状态，兜底监听没有补发/漏发的开始与结束
            Boolean inNavi = queryBool("is_in_navi");
            if (inNavi != null && inNavi != sNaviActive) {
                sNaviActive = inNavi;
                emitNavi(inNavi);
                if (inNavi) {
                    queryAndEmit("get_remain_info");
                    queryAndEmit("get_ahead_traffic_light_text");
                    queryAndEmit("get_ahead_road_condition_text");
                    sLastRemainEventElapsed = now;
                    sLastRoadQueryElapsed = now;
                }
            }
            if (sNaviActive) {
                // 红绿灯剩余数量没有独立事件，靠文案查询（约 2 秒一次）
                queryAndEmit("get_ahead_traffic_light_text");
                // 路况文字没有独立事件（结构化路况回调仅在分段变化时来，且不一定覆盖全程），
                // 4 秒轮询一次保证 12 秒有效期内的“沿途畅通/缓行/拥堵”持续刷新。
                if (sLastRoadQueryElapsed == 0L || now - sLastRoadQueryElapsed > 4000L) {
                    queryAndEmit("get_ahead_road_condition_text");
                    sLastRoadQueryElapsed = now;
                }
                // 如果 remain 事件停更 6 秒，主动查询 remain_info 兜底
                if (sLastRemainEventElapsed == 0L || now - sLastRemainEventElapsed > 6000L) {
                    queryAndEmit("get_remain_info");
                    sLastRemainEventElapsed = now;
                }
            }
            sleep(2000);
        }
        log("connectLoop exit");
        try {
            Process.killProcess(Process.myPid());
        } catch (Throwable ignored) {
        }
    }

    public static void main(String[] args) {
        try {
            Looper.prepareMainLooper();
            sMainHandler = new Handler(Looper.getMainLooper());
            try {
                sOut = new PrintStream(new FileOutputStream(FileDescriptor.out), true, "UTF-8");
            } catch (Throwable ignored) {
            }
            JSONObject start = new JSONObject();
            start.put("t", "status");
            start.put("s", "starting");
            start.put("pid", Process.myPid());
            emit(start);
            sLastStatus = "starting";
            log("start pid=" + Process.myPid() + " uid=" + Process.myUid());

            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        connectLoop();
                    } catch (Throwable e) {
                        log("connectLoop fatal: " + e);
                        sClosing = true;
                    }
                }
            }, "baidu-bridge-connect");
            t.setDaemon(false);
            t.start();

            // 桌面进程通过 stdin 管道持有本进程：桌面退出/重启/关闭管道时 stdin 立刻 EOF，
            // 主动退出，避免残留孤儿 helper 继续占着百度服务监听。
            Thread inWatch = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        while (System.in.read() != -1) {
                            // 桌面不会向 stdin 写数据，只用来感知管道关闭
                        }
                    } catch (Throwable ignored) {
                    }
                    sClosing = true;
                    log("stdin closed, exiting");
                    try {
                        Process.killProcess(Process.myPid());
                    } catch (Throwable ignored) {
                    }
                }
            }, "baidu-bridge-stdin");
            inWatch.setDaemon(true);
            inWatch.start();
            Looper.loop();
        } catch (Throwable t) {
            log("fatal: " + t);
            sClosing = true;
            try {
                Process.killProcess(Process.myPid());
            } catch (Throwable ignored) {
            }
        }
    }
}