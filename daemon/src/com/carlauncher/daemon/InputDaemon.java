package com.carlauncher.daemon;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputEvent;
import android.view.MotionEvent;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * 常驻 root 进程：触摸注入 + 应用启动。
 *
 * 为什么必须单开一个进程：
 *   `su -c input ...` 每次都要 fork 一个 su、再 fork 一个 app_process、起一个完整
 *   JVM，一次 100~300ms。一个拖动动作有几十个 MOVE，光进程创建就把 CPU 占满，
 *   事件还在队列里越积越多 —— 表现就是"手指划过去，半天才动一下"。
 *   这里把 JVM 成本摊到一次，之后每个事件只有一次 socket 写 + 一次 binder。
 *
 * 为什么要在这里启动应用，而不是继续用 `am start --display`：
 *   am 每启动一个应用同样要 fork 一个 JVM；更要紧的是它在真机上被反复无视
 *   --display，任务总是落回主屏。这里是 uid=0 直接 binder 调
 *   IActivityManager.startActivity，Bundle 里带 launchDisplayId，
 *   和系统应用自己启动应用是同一条路，不经过 am 的参数解析。
 *
 * 协议（纯文本，一行一条）：
 *   D <displayId> <x> <y>   DOWN
 *   M <displayId> <x> <y>   MOVE
 *   U <displayId> <x> <y>   UP
 *   T <displayId> <x> <y>   点击（DOWN+UP）
 *   S <displayId> <pkg> <cls>  启动应用，回一行 OK/ERR
 *   X                       断开
 * 触摸不回包，只有出错才回一行 "ERR ..."，省掉来回的 RTT；S 一定回一行。
 */
public class InputDaemon {

    public static final int DEFAULT_PORT = 39001;

    private static Object inputManager;
    private static Method injectMethod;
    private static Method setDisplayId;
    private static long downTime = 0L;

    /** 触摸流的注入线程。读 stdin 的循环不能等注入完成，否则一个卡顿的手势
     *  会把后面所有指令（包括启动应用）一起堵住。 */
    private static java.util.concurrent.ArrayBlockingQueue<String> touchQ;
    private static volatile Thread touchThread;

    /** IActivityManager 的 binder 代理，uid=0 下直接用 */
    private static Object iam;
    private static Method startActivityMethod;
    /** 搬 task 到别的栈。`am stack move-task` 要 fork 一个 JVM（1 秒以上），
     *  这里直接 binder 调用，几十毫秒。 */
    private static Method moveTaskMethod;

    /** IActivityTaskManager.moveStackToDisplay(stackId, displayId)，把整块栈搬回某屏 */
    private static Method moveStackMethod;
    private static Method getTasksMethod;
    private static final java.util.List<Method> taskMethods = new java.util.ArrayList<Method>();
    private static Method taskMethod;
    private static Method stackProbeMethod;

    /** 落点守护表：pkg -> {它必须待着的 displayId, 盯着的 taskId（0=按包名找）} */
    private static final java.util.concurrent.ConcurrentHashMap<String, int[]> guards =
            new java.util.concurrent.ConcurrentHashMap<String, int[]>();
    private static volatile boolean guardLoopStarted = false;

    public static void main(String[] args) {
        try {
            initInject();
        } catch (Throwable t) {
            System.out.println("ERR init " + t);
            System.out.flush();
            return;
        }
        // 启动能力单独初始化：拿不到也不该影响触摸注入
        try {
            initStart();
        } catch (Throwable t) {
            System.out.println("WARN start-unavailable " + t);
            System.out.flush();
        }
        // 落点守护线程先等着：宿主登记了要盯的应用才真正开始轮询
        try {
            startGuardLoop();
        } catch (Throwable ignore) {
        }

        // 默认走 stdio：宿主用 su 起本进程，直接拿它的 stdin/stdout 收发，
        // 不经过网络。这一点很关键 —— root 进程开的 tcp 端口，普通 app 连过去
        // 会被 SELinux 拦掉（模拟器上实测连不上）；管道是宿主自己的 fd，没有这问题。
        if (args.length == 0 || "--stdio".equals(args[0])) {
            System.out.println("READY");
            System.out.flush();
            loop(new BufferedReader(new InputStreamReader(System.in)));
            return;
        }

        // 也可以按端口跑（调试用）
        int port = DEFAULT_PORT;
        try {
            port = Integer.parseInt(args[0]);
        } catch (Throwable ignore) {
        }
        try {
            ServerSocket ss = new ServerSocket(port, 8, InetAddress.getByName("127.0.0.1"));
            System.out.println("PORT " + ss.getLocalPort());
            System.out.flush();
            while (true) {
                Socket s = ss.accept();
                serve(s);
            }
        } catch (Throwable t) {
            System.out.println("ERR main " + t);
            System.out.flush();
        }
    }

    private static void serve(Socket s) {
        try {
            s.setTcpNoDelay(true);
            loop(new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8")));
        } catch (Throwable ignore) {
        }
    }

    /** 读一行执行一条，正常不回包，出错才回 "ERR ..." */
    private static void loop(BufferedReader r) {
        PrintWriter w = new PrintWriter(System.out, true);
        try {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty()) continue;
                char op = line.charAt(0);
                if (op == 'X') return;
                try {
                    String[] p = line.substring(1).trim().split("\\s+");
                    // S 是唯一需要应答的指令：宿主必须知道这次到底启没启起来
                    // 参数：S <displayId> <pkg> <cls> [left top right bottom]
                    if (op == 'S') {                        if (p.length < 3) {
                            w.println("ERR S args");
                            continue;
                        }
                        try {
                            int sid = Integer.parseInt(p[0]);
                            android.graphics.Rect bounds = null;
                            if (p.length >= 7) {
                                bounds = new android.graphics.Rect(
                                        Integer.parseInt(p[3]), Integer.parseInt(p[4]),
                                        Integer.parseInt(p[5]), Integer.parseInt(p[6]));
                            }
                            w.println(start(sid, p[1], p[2], bounds));
                        } catch (Throwable t) {
                            w.println("ERR S " + t);
                        }
                        continue;
                    }
                    // Y <displayId> <stackId> <pkg> <cls> [l t r b]：启动并立刻搬进目标栈。
                    //
                    // 存在的意义：应用就算带着 launchBounds 起在主屏，也要几十到几百
                    // 毫秒窗口才会真正贴上去 —— 那几百毫秒里它就"单独占着屏幕"。
                    // 只要在这之前把它搬进虚拟屏，用户就完全看不到它在主屏上出现过。
                    // 所以这里不用宿主来回跑 am 命令（一去一回一秒多），而是同一个
                    // 进程里"启动 → 每 10ms 查一次 task → 立刻搬"，全程几十毫秒。
                    if (op == 'Y') {
                        if (p.length < 4) {
                            w.println("ERR Y args");
                            continue;
                        }
                        try {
                            int yid = Integer.parseInt(p[0]);
                            int ystack = Integer.parseInt(p[1]);
                            android.graphics.Rect yb = null;
                            if (p.length >= 8) {
                                yb = new android.graphics.Rect(
                                        Integer.parseInt(p[4]), Integer.parseInt(p[5]),
                                        Integer.parseInt(p[6]), Integer.parseInt(p[7]));
                            }
                            w.println(startInStack(yid, ystack, p[2], p[3], yb));
                        } catch (Throwable t) {
                            w.println("ERR Y " + t);
                        }
                        continue;
                    }
                    // V <taskId> <stackId>：把 task 搬到指定栈，回 OK/ERR。
                    // 走 binder 直调，替代每次 fork 一个 JVM 的 `am stack move-task`。
                    if (op == 'V') {
                        if (p.length < 2) {
                            w.println("ERR V args");
                            continue;
                        }
                        try {
                            int tid = Integer.parseInt(p[0]);
                            int sid = Integer.parseInt(p[1]);
                            w.println(moveTask(tid, sid));
                        } catch (Throwable t) {
                            w.println("ERR V " + t);
                        }
                        continue;
                    }
                    // B <taskId> <displayId> [pkg] [fromDisplay]：把 task 搬到这块屏上，屏上没有栈就先建。
                    //
                    // 为什么需要：虚拟屏上的栈是系统造的，task 一搬走、栈空了就被
                    // 回收，下次再搬栈号已经换了一个。宿主只能 `am stack list` 重新
                    // 查（0.6–1.4 秒），所以每次进出容器都要付这笔钱。
                    // 这里在 root 进程里直接读 getAllStackInfos（几十毫秒），查不到
                    // 就顺手把锚点启上去把栈建出来，然后把 task 搬进去 ——
                    // 宿主不必知道栈号，也不必付查表的钱。
                    //
                    // 带 pkg 时先按包名在 fromDisplay 那块屏上把 taskId 校正一遍，
                    // 免掉应用重启后搬旧号"假成功"（回包里回 tid=，宿主据此更新记忆）。
                    if (op == 'B') {
                        if (p.length < 2) {
                            w.println("ERR B args");
                            continue;
                        }
                        try {
                            int bt = Integer.parseInt(p[0]);
                            int bd = Integer.parseInt(p[1]);
                            String bp = p.length >= 3 ? p[2] : null;
                            int bf = -1;
                            if (p.length >= 4) {
                                try {
                                    bf = Integer.parseInt(p[3]);
                                } catch (Throwable ignore) {
                                }
                            }
                            w.println(bringTo(bt, bd, bp, bf));
                        } catch (Throwable t) {
                            w.println("ERR B " + t);
                        }
                        continue;
                    }
                    // G <displayId> <pkg> [taskId]：登记"这个应用必须待在这块屏上"，<displayId> < 0 撤销。
                    //
                    // 为什么需要常驻盯而不是启动时校验一次：开机自动恢复时任务确实能在
                    // 几十毫秒内进容器（Y 会回 OK），但虚拟屏上的栈是系统造的，栈一旦
                    // 被回收，ATMS 会把里面的 task 整体弹回主屏 —— 时间点在启动后一两秒
                    // 到十几秒之间。宿主只复核一次抓不住，表现就是断电重启后高德最后
                    // 落成主屏全屏、容器里空着。
                    //
                    // 带 taskId 是有原因的：这台 ROM 的 getAllStackInfos 只给 StackInfo，
                    // 里面有 taskIds 但没有"每个 task 属于谁"，栈里又常常锚点和应用混在
                    // 一起（锚点在顶层时 topActivity 根本不是应用），按包名认不可靠。
                    if (op == 'G') {
                        if (p.length < 2) {
                            w.println("ERR G args");
                            continue;
                        }
                        try {
                            int gd = Integer.parseInt(p[0]);
                            if (gd < 0) {
                                guards.remove(p[1]);
                            } else {
                                int gTask = 0;
                                if (p.length >= 3) {
                                    try {
                                        gTask = Integer.parseInt(p[2]);
                                    } catch (Throwable ignore) {
                                    }
                                }
                                guards.put(p[1], new int[]{gd, gTask});
                            }
                            startGuardLoop();
                            android.util.Log.i("InputDaemonD", "guard set display=" + gd
                                    + " pkg=" + p[1] + " task=" + (guards.containsKey(p[1])
                                    ? guards.get(p[1])[1] : -999) + " n=" + guards.size());
                            w.println("OK " + guards.size());
                        } catch (Throwable t) {
                            w.println("ERR G " + t);
                        }
                        continue;
                    }
                    // P <displayId> <action> <downTime> <eventTime> <n> <id x y>...
                    //
                    // 整条手势的实时流：每个事件一行，把宿主 View 收到的
                    // MotionEvent 原样搬过来（含多指）。用它替代 T/tap 的理由：
                    //   1. 点击不用等抬手，按下那一刻就进应用，手感跟原生一样；
                    //   2. 拖动是逐帧的，地图能跟手，而不是抬手才瞬移；
                    //   3. 双指同时在手（ACTION_POINTER_DOWN/UP）也能表达，
                    //      捏合缩放/旋转才有了可能。
                    // 不回包：回包会引入一次 RTT，且触摸流的时序不能被等待打乱。
                    if (op == 'P') {
                        startTouchLoop();
                        String q = line.substring(1).trim();
                        if (!touchQ.offer(q)) {
                            // 满了丢最旧的：拖动要的是"手指现在在哪"，
                            // 补播中间轨迹只会让延迟越滚越大。
                            touchQ.poll();
                            touchQ.offer(q);
                        }
                        continue;
                    }
                    // W <displayId> <stackId> <pkg> <uri...>：把一条 VIEW 深度链接投到某块屏的某个栈。
                    //
                    // 为什么需要：桌面自己 startActivity 带 launchDisplayId 会被这台
                    // ROM 静默改投主屏（普通 App 没有 INTERCEPT_CROSS_DISPLAYS），
                    // 所以之前只能 fork 一个 `am start --display` —— 每次一个 JVM，
                    // 实测 0.6~1.2 秒，用户点"回家/加油站"要等这么久高德才动。
                    // uid=0 不受这条限制，这里 binder 直调，来回十几毫秒。
                    //
                    // 为什么还要 stackId：只给 launchDisplayId 时，系统会把容器屏上
                    // 那个 singleTask 的 task 先"切到主屏前台"再处理这条意图 ——
                    // 用户点一下首页的加油站，整块屏幕被地图顶掉一下。带上容器栈号，
                    // 决策从栈开始，就在那个栈里走 onNewIntent，不经过主屏。
                    if (op == 'W') {
                        if (p.length < 4) {
                            w.println("ERR W args");
                            continue;
                        }
                        try {
                            int wd = Integer.parseInt(p[0]);
                            int ws = Integer.parseInt(p[1]);
                            // uri 从第四个 token 起原样拼回去（里面可能带空格）
                            StringBuilder ub = new StringBuilder();
                            for (int i = 3; i < p.length; i++) {
                                if (i > 3) ub.append(' ');
                                ub.append(p[i]);
                            }
                            w.println(startUri(wd, ws, p[2], ub.toString()));
                        } catch (Throwable t) {
                            w.println("ERR W " + t);
                        }
                        continue;
                    }
                    int did = Integer.parseInt(p[0]);
                    float x = f(p, 1), y = f(p, 2);
                    if (op == 'D') {
                        touch(did, MotionEvent.ACTION_DOWN, x, y);
                    } else if (op == 'M') {
                        touch(did, MotionEvent.ACTION_MOVE, x, y);
                    } else if (op == 'U') {
                        touch(did, MotionEvent.ACTION_UP, x, y);
                    } else if (op == 'T') {
                        touch(did, MotionEvent.ACTION_DOWN, x, y);
                        touch(did, MotionEvent.ACTION_UP, x, y);
                    } else {
                        w.println("ERR unknown op " + op);
                    }
                } catch (Throwable t) {
                    w.println("ERR " + t);
                }
            }
        } catch (Throwable ignore) {
        }
    }

    /**
     * 原厂「主页」键拿不到，这里留一份实测结论，免得下次再从输入层重新试一遍：
     *
     * 桌面已经是系统主屏时按 HOME，AMS 认为"已经在家了"，既不起新实例也不发
     * onNewIntent —— ActivityRecord 里的 intent 一个字节都没变（dumpsys 实测），
     * 所以只能自己去看输入流。但这台 ROM 的 InputManager 只有
     * monitorGestureInput(String, int)：它返回的 InputMonitor 只收触摸，
     * KEYCODE_HOME / BACK / A 一个都收不到；monitorInput(String) 和
     * nativeRegisterInputMonitor 在这个 framework 里根本不存在。
     *
     * 结论：HOME 键只能走两条路 ——
     *   1. 系统发的 CLOSE_SYSTEM_DIALOGS 广播（见 MainActivity 的 homeKeyReceiver）；
     *   2. 从别的应用回到桌面时的 HOME intent（MainActivity.onNewIntent）。
     */
    private static void initInject() throws Exception {
        Class<?> c = Class.forName("android.hardware.input.InputManager");
        inputManager = c.getMethod("getInstance").invoke(null);
        // 模式 0 = INJECT_INPUT_EVENT_MODE_ASYNC，不阻塞等分发完成
        injectMethod = c.getMethod("injectInputEvent", InputEvent.class, int.class);
        setDisplayId = MotionEvent.class.getMethod("setDisplayId", int.class);
    }

    /**
     * 拿 IActivityManager 的 binder 代理，并挑出要用的那个 startActivity 重载。
     *
     * ActivityManager.getService() 是 hidden API，普通 App 反射会被拦；这里是
     * app_process 以 uid=0 起的进程，不受 hidden API 限制。
     *
     * startActivity 有一堆重载，各 ROM 还不完全一样，所以不写死签名，按
     * "10 个参数、第 1 个是 IApplicationThread、最后一个 Bundle"去认。
     */
    private static void initStart() throws Exception {
        Class<?> amCls = Class.forName("android.app.ActivityManager");
        Method getService = amCls.getDeclaredMethod("getService");
        getService.setAccessible(true);
        iam = getService.invoke(null);

        Class<?> iat = Class.forName("android.app.IApplicationThread");
        for (Method m : iam.getClass().getMethods()) {
            if (!"startActivity".equals(m.getName())) continue;
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length == 10 && ps[0] == iat && ps[9] == Bundle.class) {
                startActivityMethod = m;
                break;
            }
        }
        if (startActivityMethod == null) throw new NoSuchMethodException("startActivity/10");

        // moveTaskToStack(int, int, boolean)，各 ROM 名字一致，参数类型也一样
        for (Method m : iam.getClass().getMethods()) {
            if (!"moveTaskToStack".equals(m.getName())) continue;
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length == 3 && ps[0] == int.class && ps[1] == int.class && ps[2] == boolean.class) {
                moveTaskMethod = m;
                break;
            }
        }
        if (moveTaskMethod == null) {
            System.out.println("WARN move-unavailable no moveTaskToStack");
            System.out.flush();
        }

        // moveStackToDisplay(int stackId, int displayId)：把整块栈搬回某块屏。
        // 比 moveTaskToStack 更对路 —— 实测被侧拉走的是"整个栈"（栈的 bounds
        // 也会被改成主屏尺寸），只搬 task 的话尺寸还留在主屏那套，画面会是
        // "一整块屏里一小格地图"。
        for (Method m : iam.getClass().getMethods()) {
            if (!"moveStackToDisplay".equals(m.getName())) continue;
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length == 2 && ps[0] == int.class && ps[1] == int.class) {
                moveStackMethod = m;
                break;
            }
        }

        // getTasks(...) 各 ROM 的重载数量不一样（AOSP 10 是 4 个参数，有的 ROM 带
        // isHighPriority、有的干脆换成 getFilteredTasks）。这里把只要"第一个 int、
        // 其余是 int/boolean"的都收下，运行时挨个试，哪个能返回 List 就用哪个。
        for (Method m : iam.getClass().getMethods()) {
            if (!"getTasks".equals(m.getName())) continue;
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length < 2 || ps[0] != int.class) continue;
            boolean ok = true;
            for (Class<?> c : ps) {
                if (c != int.class && c != boolean.class && c != String.class) {
                    ok = false;
                    break;
                }
            }
            if (!ok) continue;
            taskMethods.add(m);
            System.out.println("INFO getTasks/" + ps.length + " " + java.util.Arrays.toString(ps));
        }
        System.out.flush();
        if (taskMethods.isEmpty()) {
            System.out.println("WARN tasks-unavailable no getTasks");
            System.out.flush();
        }
        android.util.Log.i("InputDaemonD", "init done tasks=" + taskMethods.size()
                + " move=" + (moveTaskMethod != null));

        // 这台 ROM 的 IActivityTaskManager 上没有 getTasks，但大概率还留着
        // getAllStackInfos 一类的"整栈快照"。有它就能在启动后十几毫秒认出
        // 新 task 并搬走，不必等宿主那边跑 `am stack list`（一次一秒）。
        String[] probes = {"getAllStackInfos", "getAllStackInfosOnDisplay", "getStacks",
                "getAllRootTaskInfos", "getRootTaskInfos"};
        for (String name : probes) {
            for (Method m : iam.getClass().getMethods()) {
                if (!m.getName().equals(name)) continue;
                Class<?>[] ps = m.getParameterTypes();
                Object r = null;
                try {
                    if (ps.length == 0) {
                        r = m.invoke(iam);
                    } else if (ps.length == 1 && ps[0] == int.class) {
                        r = m.invoke(iam, Integer.valueOf(-1));
                    } else {
                        continue;
                    }
                } catch (Throwable t) {
                    android.util.Log.i("InputDaemonD", "probe " + name + "/" + ps.length + " 失败 " + t);
                    continue;
                }
                int n = (r instanceof java.util.List) ? ((java.util.List<?>) r).size() : -1;
                android.util.Log.i("InputDaemonD", "probe " + name + "/" + ps.length
                        + " -> " + (r == null ? "null" : r.getClass().getName()) + " n=" + n);
                if (n > 0 && stackProbeMethod == null) {
                    stackProbeMethod = m;
                    android.util.Log.i("InputDaemonD", "选中栈快照 " + name + "/" + ps.length);
                }
            }
        }
    }

    private static Object callTasks(Method m) {
        try {
            Class<?>[] ps = m.getParameterTypes();
            Object[] args = new Object[ps.length];
            for (int i = 0; i < ps.length; i++) {
                if (ps[i] == int.class) {
                    // 第 0 个是 maxNum；其余 int（displayId / isHighPriority 之类）给 -1
                    args[i] = (i == 0) ? Integer.valueOf(300) : Integer.valueOf(-1);
                } else if (ps[i] == boolean.class) {
                    args[i] = Boolean.FALSE;
                } else {
                    args[i] = null;
                }
            }
            return m.invoke(iam, args);
        } catch (Throwable t) {
            return null;
        }
    }

    private static java.util.List<?> taskList() {
        if (iam == null) return null;
        if (taskMethod != null) {
            Object r = callTasks(taskMethod);
            if (r instanceof java.util.List) return (java.util.List<?>) r;
            taskMethod = null;
        }
        for (Method m : taskMethods) {
            Object r = callTasks(m);
            if (r instanceof java.util.List) {
                taskMethod = m;
                return (java.util.List<?>) r;
            }
        }
        return null;
    }

    private static Object objField(Object o, String name) {
        try {
            return o.getClass().getField(name).get(o);
        } catch (Throwable ignore) {
        }
        try {
            java.lang.reflect.Field f = o.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(o);
        } catch (Throwable ignore) {
        }
        return null;
    }

    private static int intFieldDeep(Object o, String name) {
        Object v = objField(o, name);
        return (v instanceof Integer) ? ((Integer) v).intValue() : -1;
    }

    /** 一个栈里的 task 列表。字段名各 ROM 不同，认不出来就扫字段找带 taskId 的 List */
    private static java.util.List<?> tasksOf(Object stack) {
        Object v = objField(stack, "mTasks");
        if (v instanceof java.util.List) return (java.util.List<?>) v;
        for (java.lang.reflect.Field f : stack.getClass().getDeclaredFields()) {
            try {
                f.setAccessible(true);
                Object x = f.get(stack);
                if (!(x instanceof java.util.List)) continue;
                java.util.List<?> l = (java.util.List<?>) x;
                if (l.isEmpty()) continue;
                for (Object e : l) {
                    if (intFieldDeep(e, "taskId") > 0) return l;
                }
            } catch (Throwable ignore) {
            }
        }
        return null;
    }

    private static void dumpShape(Object o, String tag) {
        if (o == null) return;
        StringBuilder sb = new StringBuilder(tag + " " + o.getClass().getName() + " :");
        for (java.lang.reflect.Field f : o.getClass().getDeclaredFields()) {
            sb.append(' ').append(f.getName()).append('/').append(f.getType().getSimpleName());
        }
        android.util.Log.i("InputDaemonD", sb.toString());
    }
    /** 从 TaskRecord 上认出属于哪个包 */
    private static String taskPkg(Object task) {
        Object intent = objField(task, "intent");
        if (intent instanceof Intent) {
            ComponentName cn = ((Intent) intent).getComponent();
            if (cn != null) return cn.getPackageName();
        }
        String[] names = {"realActivity", "origActivity", "mActivityComponent"};
        for (String n : names) {
            Object v = objField(task, n);
            if (v instanceof ComponentName) return ((ComponentName) v).getPackageName();
        }
        return null;
    }

    /**
     * 在"整栈快照"里找某个包刚出现的 task，返回 {taskId, displayId, stackId}。
     *
     * 为什么不用 getTasks：这台 ROM 的 IActivityTaskManager 根本没这个方法
     * （实测 tasks=0），但 getAllStackInfos 还在，能一次拿到所有栈和里面的 task。
     */
    private static int[] findNewTask(String pkg, java.util.Set<Integer> known) {
        Object r = snapshot();
        if (!(r instanceof java.util.List)) return null;
        for (Object st : (java.util.List<?>) r) {
            int[] ids = (int[]) objField(st, "taskIds");
            if (ids == null) continue;
            Object top = objField(st, "topActivity");
            String topPkg = (top instanceof ComponentName) ? ((ComponentName) top).getPackageName() : null;
            if (!pkg.equals(topPkg)) continue;
            int sid = intFieldDeep(st, "stackId");
            int did = intFieldDeep(st, "displayId");
            for (int id : ids) {
                if (id > 0 && !known.contains(id)) return new int[]{id, did, sid};
            }
        }
        return null;
    }

    /** 快照里某个 task 现在在哪个 display（找不到给 -1） */
    private static int displayOfTask(int taskId) {
        Object r = snapshot();
        if (!(r instanceof java.util.List)) return -1;
        for (Object st : (java.util.List<?>) r) {
            int[] ids = (int[]) objField(st, "taskIds");
            if (ids == null) continue;
            for (int id : ids) {
                if (id == taskId) return intFieldDeep(st, "displayId");
            }
        }
        return -1;
    }

    /** 快照里属于该包、已在场的 taskId（启动前先记下来，免得搬错僵尸 task） */
    private static void collectKnown(String pkg, java.util.Set<Integer> out) {
        Object r = snapshot();
        if (!(r instanceof java.util.List)) return;
        for (Object st : (java.util.List<?>) r) {
            int[] ids = (int[]) objField(st, "taskIds");
            if (ids == null) continue;
            for (int id : ids) {
                if (id > 0) out.add(id);
            }
        }
    }

    /** 整栈快照：getAllStackInfos 一次拿回所有栈（里面是 StackInfo，字段都是公开的） */
    private static Object snapshot() {
        if (stackProbeMethod == null) return null;
        try {
            return stackProbeMethod.getParameterTypes().length == 0
                    ? stackProbeMethod.invoke(iam)
                    : stackProbeMethod.invoke(iam, Integer.valueOf(-1));
        } catch (Throwable t) {
            return null;
        }
    }

    /** 反射读 TaskInfo 的某个 int 字段（taskId / displayId / stackId），读不到给 -1 */
    private static int intField(Object info, String name) {
        try {
            java.lang.reflect.Field f = info.getClass().getField(name);
            return f.getInt(info);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** TaskInfo 里能代表"这是哪个应用"的组件名 */
    private static String pkgField(Object info) {
        String[] names = {"topActivity", "baseActivity", "origActivity", "realActivity"};
        for (String n : names) {
            try {
                java.lang.reflect.Field f = info.getClass().getField(n);
                Object v = f.get(info);
                if (v instanceof ComponentName) return ((ComponentName) v).getPackageName();
            } catch (Throwable ignore) {
            }
        }
        return null;
    }

    /**
     * 启动 + 立刻搬进目标 stack。
     *
     * 先把目标包"已经存在的 taskId"记下来，启动之后只认新出现的那个 ——
     * 这样不会误搬上一次残留的僵尸 task。
     * 搬到位置后再核对一次 displayId，被系统弹回去就再搬，最多 1.2 秒。
     */
    private static String startInStack(int displayId, int stackId, String pkg, String cls,
                                       android.graphics.Rect bounds) {
        if (iam == null || startActivityMethod == null) return "ERR no-ams";
        java.util.HashSet<Integer> before = new java.util.HashSet<Integer>();
        collectKnown(pkg, before);

        String r = start(displayId, stackId, pkg, cls, bounds);
        if (!r.startsWith("OK")) return r;
        if (stackProbeMethod == null || stackId <= 0) return r + " notrack";

        // 认 task：每 8ms 看一次整栈快照，通常一两圈就看到，全程几十毫秒
        int tid = -1;
        long t0 = android.os.SystemClock.uptimeMillis();
        while (android.os.SystemClock.uptimeMillis() - t0 < 600) {
            int[] hit = findNewTask(pkg, before);
            if (hit != null) {
                tid = hit[0];
                android.util.Log.i("InputDaemonD", "got task=" + tid + " snap=" + hit[1]);
                break;
            }
            try {
                Thread.sleep(8);
            } catch (Throwable ignore) {
            }
        }
        if (tid <= 0) return "ERR no-task";

        // 搬：搬到快照回读确实在目标 display 为止
        long t1 = android.os.SystemClock.uptimeMillis();
        int tries = 0;
        while (android.os.SystemClock.uptimeMillis() - t1 < 1200) {
            tries++;
            String mv = moveTask(tid, stackId);
            if (displayOfTask(tid) == displayId) {
                long ms = android.os.SystemClock.uptimeMillis() - t0;
                android.util.Log.i("InputDaemonD", "moved task=" + tid + " tries=" + tries + " in " + ms + "ms");
                return "OK " + tid + " t=" + tries + " ms=" + ms;
            }
            if (!mv.startsWith("OK")) return "ERR move " + mv;
            try {
                Thread.sleep(10);
            } catch (Throwable ignore) {
            }
        }
        return "ERR unstacked " + tid;
    }

    /** 把 task 搬进指定 stack；AMS 拒绝时抛异常，宿主会退回 am 命令 */
    private static String moveTask(int taskId, int stackId) {
        if (iam == null || moveTaskMethod == null) return "ERR no-ams";
        try {
            moveTaskMethod.invoke(iam, taskId, stackId, true);
            return "OK";
        } catch (Throwable t) {
            Throwable c = t;
            while (c.getCause() != null) c = c.getCause();
            return "ERR " + c.getClass().getSimpleName() + ": " + c.getMessage();
        }
    }

    /** 我们自己的透明锚点：它只是用来把一块屏的栈"撑住" */
    private static final String ANCHOR_PKG = "com.example.carlauncher";
    private static final String ANCHOR_CLS = "com.example.carlauncher.FreeformAnchor";

    /**
     * 这个 task 是不是已经待在指定屏的栈里。
     *
     * 守卫原来只看 displayOfTask 读出来的 displayId —— 那一步在虚拟屏上会读错
     * （实测容器屏 stack displayId=9、task 也在它下面，读出来却是 0），
     * 于是判成"跑回主屏了"，去搬；容器屏当时没有可用栈，bringTo 就补建锚点，
     * 锚点 START_TASK_TO_FRONT 让整块主屏做一次任务切换 ——
     * 用户看到的就是"点一下首页的按钮，屏幕切一次全屏"。
     * 这里直接比对"这个 taskId 在不在那块屏的 taskIds 里"，不依赖 displayId 字段。
     */
    private static boolean taskInStackOf(int taskId, int displayId) {
        Object r = snapshot();
        if (!(r instanceof java.util.List)) return false;
        for (Object st : (java.util.List<?>) r) {
            if (intFieldDeep(st, "displayId") != displayId) continue;
            int[] ids = (int[]) objField(st, "taskIds");
            if (ids == null) continue;
            for (int id : ids) if (id == taskId) return true;
        }
        return false;
    }

    /** 这块屏上有哪个栈（没有给 -1；栈号 0 是 home 栈，不能当搬迁目标，跳过） */
    private static int stackOnDisplay(int displayId) {
        Object r = snapshot();
        if (!(r instanceof java.util.List)) return -1;
        for (Object st : (java.util.List<?>) r) {
            if (intFieldDeep(st, "displayId") != displayId) continue;
            int sid = intFieldDeep(st, "stackId");
            if (sid > 0) return sid;
        }
        return -1;
    }

    /**
     * 在某块屏上开一个透明锚点，把这块屏的栈撑出来。
     *
     * 主屏（display 0）也要用：主屏平时只有 home 栈（id=0），而
     * `moveTaskToStack(task, 0)` 会直接抛 IllegalArgumentException
     * （实测 "Attempt to move task to stack 0"），所以想把应用搬回主屏全屏，
     * 必须先有一个非 home 的栈。强制 fullscreen 窗口模式起一个锚点，
     * 系统就会为它单开一个栈 —— 和 `am start --display 0 --windowingMode 1`
     * 效果一样，但走 binder，几百毫秒而不是一秒多。
     */
    private static String startAnchorOn(int displayId) {
        if (iam == null || startActivityMethod == null) return "ERR no-ams";
        try {
            Intent intent = new Intent();
            intent.setClassName(ANCHOR_PKG, ANCHOR_CLS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ActivityOptions opts = ActivityOptions.makeBasic();
            opts.setLaunchDisplayId(displayId);
            try {
                Method m = ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class);
                m.invoke(opts, 1 /* WINDOWING_MODE_FULLSCREEN */);
            } catch (Throwable ignore) {
            }
            Bundle b = opts.toBundle();
            startActivityMethod.invoke(iam, null, ANCHOR_PKG, intent, null, null, null, 0, 0, null, b);
            return "OK";
        } catch (Throwable t) {
            Throwable c = t;
            while (c.getCause() != null) c = c.getCause();
            return "ERR " + c.getClass().getSimpleName() + ": " + c.getMessage();
        }
    }

    /**
     * 把 task 搬到某块屏（屏上没有栈就先建一个）。
     *
     * 回 "OK sid=N t=<毫秒>" 或 "ERR ..."。
     */
    private static String bringTo(int taskId, int displayId) {
        return bringTo(taskId, displayId, null, -1);
    }

    /**
     * 同上，但带包名：搬家之前先用内存快照把 taskId 校正一遍。
     *
     * 应用被系统重启（高德这种自带更新/自杀重启的最常见）之后 taskId 会换号，
     * 宿主手里那个旧号搬起来"成功但搬的是空气" —— 用户点全屏毫无反应。
     * 宿主自己查一次要 fork dumpsys（实测多 300ms 上下），这里读的是已经拿到的
     * 内存栈快照，等于顺手的事。回包里带上真正用的 taskId，宿主据此更新记忆。
     */
    private static String bringTo(int taskId, int displayId, String pkg, int fromDisplay) {
        if (iam == null || moveTaskMethod == null) return "ERR no-ams";
        long t0 = SystemClock.uptimeMillis();
        if (pkg != null && pkg.length() > 0) {
            int[] hit = findTaskOfPkg(pkg, fromDisplay);
            if (hit != null && hit[0] > 0) taskId = hit[0];
        }
        int sid = stackOnDisplay(displayId);
        if (sid <= 0) {
            // 这块屏一个能用的栈都没有 —— 通常是容器里的任务被搬空、栈被系统回收了；
            // 主屏则是只有 home 栈（不能当搬迁目标）。启一个透明锚点把栈撑出来，
            // 之后每 8ms 看一眼，一般几十毫秒就有。
            startAnchorOn(displayId);
            while (SystemClock.uptimeMillis() - t0 < 1500) {
                sid = stackOnDisplay(displayId);
                if (sid > 0) break;
                try {
                    Thread.sleep(8);
                } catch (Throwable ignore) {
                }
            }
            if (sid <= 0) return "ERR nostack";
        }
        String mv = moveTask(taskId, sid);
        return mv + " sid=" + sid + " tid=" + taskId
                + " t=" + (SystemClock.uptimeMillis() - t0);
    }

    /** 快照里找这个包正在显示的 task，回 {taskId, displayId}；没有给 null */
    private static int[] findTaskOfPkg(String pkg) {
        return findTaskOfPkg(pkg, -1);
    }

    /**
     * 同上，但优先要"在某块屏上"的那一份。
     *
     * 一个包在不同屏各有一份 task 的情况不多，但"上一次搬失败了、两边都留着"
     * 是有的；这时候按屏挑才不会每次都挑错那一份。
     */
    private static int[] findTaskOfPkg(String pkg, int preferDisplay) {
        int[] any = null;
        Object r = snapshot();
        if (!(r instanceof java.util.List)) return null;
        for (Object st : (java.util.List<?>) r) {
            int did = intFieldDeep(st, "displayId");
            // 必须按"栈里每个 task 属于谁"来认，不能只看栈顶 topActivity：
            // 容器屏的栈是锚点栈，锚点和应用在同一个栈里，锚点跑到上层时
            // 栈顶就是 FreeformAnchor —— 只看栈顶会以为应用已经不在了。
            java.util.List<?> ts = tasksOf(st);
            if (ts != null) {
                for (Object t : ts) {
                    int tid = intFieldDeep(t, "taskId");
                    if (tid <= 0) continue;
                    if (pkg.equals(pkgOfTask(t))) {
                        int[] hit = new int[]{tid, did};
                        if (did == preferDisplay) return hit;
                        if (any == null) any = hit;
                    }
                }
            }
            int[] ids = (int[]) objField(st, "taskIds");
            if (ids == null) continue;
            Object top = objField(st, "topActivity");
            String topPkg = (top instanceof ComponentName)
                    ? ((ComponentName) top).getPackageName() : null;
            if (!pkg.equals(topPkg)) {
                // 栈顶可能是同栈里的锚点，栈底才是应用
                Object base = objField(st, "baseActivity");
                String basePkg = (base instanceof ComponentName)
                        ? ((ComponentName) base).getPackageName() : null;
                if (!pkg.equals(basePkg)) continue;
            }
            int tid = ids[ids.length - 1];
            if (tid > 0) {
                int[] hit = new int[]{tid, did};
                if (did == preferDisplay) return hit;
                if (any == null) any = hit;
            }
        }
        return any;
    }

    /** task 属于哪个包：先看启动它的 intent，再看各 ROM 的字段名 */
    private static String pkgOfTask(Object task) {
        String p = taskPkg(task);
        if (p != null) return p;
        String[] names = {"topActivity", "baseActivity", "realActivity", "origActivity"};
        for (String n : names) {
            Object v = objField(task, n);
            if (v instanceof ComponentName) return ((ComponentName) v).getPackageName();
        }
        return null;
    }

    /**
     * 落点守护：每 800ms 看一眼登记过的应用，发现被系统弹到别的屏就搬回来。
     *
     * 只在有人登记时才轮询，读的是 getAllStackInfos 的内存快照（不 fork shell），
     * 所以开销是微秒级，不会像 `am stack list` 那样和用户操作抢 shell。
     */
    private static void startGuardLoop() {
        if (guardLoopStarted) return;
        synchronized (InputDaemon.class) {
            if (guardLoopStarted) return;
            guardLoopStarted = true;
            Thread th = new Thread(new Runnable() {
                @Override
                public void run() {
                    android.util.Log.i("InputDaemonD", "guard loop started");
                    long beat = 0;
                    while (true) {
                        try {
                            Thread.sleep(800);
                            if (guards.isEmpty()) {
                                // 每 ~8 秒报一次还活着，方便判断线程是否被杀
                                if ((beat++ % 10) == 0) {
                                    android.util.Log.i("InputDaemonD", "guard idle");
                                }
                                continue;
                            }
                            for (java.util.Map.Entry<String, int[]> e : guards.entrySet()) {
                                String pkg = e.getKey();
                                int want = e.getValue()[0];
                                int tid = e.getValue()[1];
                                int did = tid > 0 ? displayOfTask(tid) : -1;
                                // 每 ~13 秒报一次心跳，正常情况下不刷日志
                                if ((beat++ % 16) == 0) {
                                    android.util.Log.i("InputDaemonD", "guard alive " + pkg
                                            + " tid=" + tid + " did=" + did + " want=" + want);
                                }
                                if (did < 0) {
                                    // taskId 还不认识 / 已经不在了：按包名找一次
                                    int[] hit = findTaskOfPkg(pkg);
                                    if (hit == null) continue; // 应用没在跑，正常状态，别刷日志
                                    tid = hit[0];
                                    did = hit[1];
                                    e.getValue()[1] = tid;
                                }
                                if (did == want) continue;
                                // 再确认一遍"它真的不在那块屏的栈里"：
                                // 快照里 task 的 displayId 在虚拟屏上会读成 0，
                                // 只看它就会误判成跑回主屏，去搬 → 补锚点 →
                                // 整块主屏被切一次（用户点按钮时看到的就是这个）。
                                if (taskInStackOf(tid, want)) continue;
                                // 读出来是 0（主屏）的，一律先不搬。
                                //
                                // 实测：容器屏上正跑着的地图，快照里 task 的归属
                                // 会被读成 0，于是守卫以为"它跑回主屏了"，去搬 ——
                                // 那块屏上没有可用的栈，bringTo 就补建锚点，锚点
                                // START_TASK_TO_FRONT 会让整个主屏做一次任务切换转场。
                                // 用户点一下首页导航卡的按钮，看到的就是"切一次全屏"。
                                // 真正的跳回主屏由宿主那边的落点核对负责，守卫不再猜。
                                if (did <= 0) {
                                    if ((beat++ % 16) == 0) {
                                        android.util.Log.i("InputDaemonD",
                                                "guard skip did=0 " + pkg + " tid=" + tid);
                                    }
                                    continue;
                                }
                                String mv = bringTo(tid, want, pkg, did);
                                android.util.Log.i("InputDaemonD", "guard " + pkg
                                        + " task=" + tid + " " + did + "->" + want + " " + mv);
                            }
                        } catch (Throwable ignore) {
                        }
                    }
                }
            }, "pane-guard");
            th.setDaemon(true);
            th.start();
        }
    }

    /**
     * 把 pkg/cls 启动到指定 display。
     *
     * 关键就是 ActivityOptions 里的 launchDisplayId —— 让应用"落回主屏"的那道
     * 判断看的正是这个值。走 binder 直调是原样送进去的，不经过 am 的参数解析，
     * 也不会在 shell 那一层被吞掉。
     */
    private static String start(int displayId, String pkg, String cls, android.graphics.Rect bounds) {
        return start(displayId, -1, pkg, cls, bounds);
    }

    /**
     * 把整块栈钉回指定屏，持续一小段时间。
     *
     * 为什么要"整栈"而不是"搬 task"：实测被侧拉走的是整个 stack，连栈的
     * bounds 都被改成主屏尺寸（`Stack id=132 bounds=[0,0][1280,720] displayId=0`）。
     * 只搬 task 回来，尺寸还留着主屏那套，画面就是"一整块屏里一小格地图"。
     *
     * 为什么要"持续"：侧拉发生在目标 activity resume 之后，可能晚几百毫秒，
     * 而且搬回去以后系统有可能再来一次。这里读内存快照（getAllStackInfos，
     * 不 fork 进程）每 12ms 看一次，预算 1.5 秒，全程无进程开销。
     */
    private static void pinBack(int stackId, int displayId, long budgetMs) {
        if (stackProbeMethod == null || moveStackMethod == null) return;
        long t0 = android.os.SystemClock.uptimeMillis();
        int moves = 0;
        while (android.os.SystemClock.uptimeMillis() - t0 < budgetMs) {
            int did = displayOfStack(stackId);
            if (did >= 0 && did != displayId) {
                try {
                    moveStackMethod.invoke(iam, stackId, displayId);
                    moves++;
                    android.util.Log.i("InputDaemonD",
                            "侧拉回搬 stack " + stackId + " " + did + " -> " + displayId + " [#" + moves + "]");
                } catch (Throwable ignore) {
                }
            }
            // 前 400ms 密一点（侧拉就发生在这一段），之后放过一点点
            try {
                Thread.sleep(android.os.SystemClock.uptimeMillis() - t0 < 400 ? 12 : 40);
            } catch (Throwable ignore) {
            }
        }
        if (moves > 0) {
            android.util.Log.i("InputDaemonD", "侧拉回搬结束 stack " + stackId + " 搬了 " + moves + " 次");
        }
    }

    /** 快照里某块栈现在挂在哪块屏；找不到给 -1 */
    private static int displayOfStack(int stackId) {
        Object r = snapshot();
        if (!(r instanceof java.util.List)) return -1;
        for (Object st : (java.util.List<?>) r) {
            if (intFieldDeep(st, "stackId") == stackId) return intFieldDeep(st, "displayId");
        }
        return -1;
    }

    /** 快照里包名匹配、最靠上那个 task：[taskId, stackId]；没有就 null */
    private static int[] topTaskOf(String pkg) {
        Object r = snapshot();
        if (!(r instanceof java.util.List)) return null;
        int[] fallback = null;
        for (Object st : (java.util.List<?>) r) {
            Object top = objField(st, "topActivity");
            String p = (top instanceof ComponentName) ? ((ComponentName) top).getPackageName() : null;
            if (p == null || !p.equals(pkg)) continue;
            int[] ids = (int[]) objField(st, "taskIds");
            if (ids == null || ids.length == 0) continue;
            int sid = intFieldDeep(st, "stackId");
            int tid = ids[ids.length - 1];
            if (tid > 0) {
                if (fallback == null) fallback = new int[]{tid, sid};
            }
        }
        return fallback;
    }

    /**
     * 把一条 VIEW 深度链接投到指定屏（替代 `am start --display`）。
     *
     * 和 [start] 的差别：那边启动的是"某个 Activity"，这边启动的是"某个 URI"，
     * 高德的回家/公司/加油站/目的地都是这种 URI。存在的理由只有一个——快：
     * am 每次都要 fork 一个 JVM，这台车机上 0.6~1.2 秒，而这里是 binder 直调。
     *
     * 不带 launchStackId / launchBounds：目标应用通常已经在容器里跑着，
     * 这条 intent 是交给"那个已有实例"的 onNewIntent，不涉及新任务往哪生。
     */
    private static String startUri(int displayId, int stackId, String pkg, String uri) {
        if (iam == null || startActivityMethod == null) return "ERR no-ams";
        if (pkg == null || pkg.isEmpty() || uri == null || uri.isEmpty()) return "ERR args";
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri));
            intent.setPackage(pkg);
            // 高德自己发的时候一定带 DEFAULT，缺了它部分入口不认（照它的小部件抄的）
            intent.addCategory(Intent.CATEGORY_DEFAULT);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

            ActivityOptions opts = ActivityOptions.makeBasic();
            // launchStackId 在 Q 上不是公开 API（setLaunchStackId 不存在），只能靠
            // launchDisplayId 把"要投到哪块屏"告诉 ATMS。ROM 随后会侧拉一次，
            // 由宿主在投递后盯几百毫秒搬回来（见 NavEngine.keepOnPane）。
            if (stackId > 0) {
                try {
                    Method m = ActivityOptions.class.getMethod("setLaunchStackId", int.class);
                    m.invoke(opts, stackId);
                } catch (Throwable ignore) {
                }
            }
            if (displayId > 0) {
                try {
                    ActivityOptions.class.getMethod("setLaunchDisplayId", int.class)
                            .invoke(opts, displayId);
                } catch (Throwable ignore) {
                    return "ERR no-launchDisplayId";
                }
            }
            Object r = startActivityMethod.invoke(iam,
                    null, pkg, intent, null, null, null, 0, 0, null, opts.toBundle());
            // ROM 会在目标 resume 之后把整块栈侧拉到主屏（连栈尺寸都改成主屏大小）。
            // 挡不住，就盯着：后台线程每 12ms 看一眼这块栈挂在哪，一被拉走就搬回来。
            // 必须异步 —— 盯 1.5 秒，同步等会把点击响应拖到一秒多。
            if (stackId > 0 && displayId > 0) {
                final int st = stackId;
                final int dz = displayId;
                Thread t = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            pinBack(st, dz, 1500);
                        } catch (Throwable ignore) {
                        }
                    }
                }, "pin-back");
                t.setDaemon(true);
                t.start();
            }
            // 0 = START_SUCCESS（和 am 的 "Starting:" 等价）
            return "OK " + r;
        } catch (Throwable t) {
            Throwable c = t;
            while (c.getCause() != null) c = c.getCause();
            return "ERR " + c.getClass().getSimpleName() + ": " + c.getMessage();
        }
    }

    /**
     * [stackId] > 0 时额外带 launchStackId：Q 的 ATMS 里
     * `ActivityStarter.getLaunchRootTask()` 认的就是这个值，比 launchDisplayId
     * 更靠前生效 —— 成功的话任务从创建起就在容器那个栈里，一帧都不会出现在主屏。
     */
    private static String start(int displayId, int stackId, String pkg, String cls,
                                android.graphics.Rect bounds) {
        if (iam == null || startActivityMethod == null) return "ERR no-ams";
        try {
            Intent intent = new Intent();
            intent.setClassName(pkg, cls);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

            ActivityOptions opts = ActivityOptions.makeBasic();
            // 辅助屏启动时**故意不带 launchDisplayId**：带着它启动，这台 ROM 的
            // ActivityStarter 会在 activity 真正 resume 后补一刀 launchToSide，
            // 把 task 塞回主屏新建的 side stack（events 日志：
            //   wm_task_moved: [1285,1,0]
            //   am_remove_task: [1285,10,launchToSide]）。
            // 改成"在主屏创建、再由 Y 在同一个进程里 8ms 一步搬进容器栈"，
            // 走的是 moveTaskToStack，不经过 launch 的决策，就不会被弹回去。
            if (displayId == 0) {
                opts.setLaunchDisplayId(0);
            }
            // 先把"从哪个栈出生"钉住：这个在 ATMS 里比 launchDisplayId 更靠前生效，
            // 一旦被认，任务创建出来就在容器屏的栈里，不必等搬。
            if (stackId > 0) {
                try {
                    Method m = ActivityOptions.class.getMethod("setLaunchStackId", int.class);
                    m.invoke(opts, stackId);
                    android.util.Log.i("InputDaemonD", "launchStackId=" + stackId + " ok");
                } catch (Throwable t) {
                    android.util.Log.w("InputDaemonD", "launchStackId 不可用: " + t);
                }
            }
            // 用 l/t/r/b 把窗口直接摆成容器大小。
            //
            // 为什么需要：这台 ROM 的 ATMS 会在某些情况下忽略 launchDisplayId，
            // 把应用投到主屏并铺满 1280x720 —— 用户看到"先全屏闪一下再缩进格子"。
            // 带上 launchBounds 之后，即便落回主屏，它也是以容器尺寸出现在容器
            // 位置，看不出来；随后 keepOn 再把它搬进虚拟屏，画面基本无缝。
            //
            // 但**只对主屏这么做**：给辅助屏启动时如果强制 freeform，ATMS 的
            // launchToSide 分支会把这个 task 当成"侧边窗口"塞回主屏的 side stack，
            // 实测日志：
            //   wm_task_moved: [1278,1,0]
            //   am_remove_task: [1278,1,launchToSide]
            // 也就是每次开机进容器一秒多后必被弹回主屏一次，只能靠守护再搬回来。
            // 辅助屏对 fullscreen 没有异议，所以那边只带 launchDisplayId。
            if (bounds != null && displayId == 0) {
                try {
                    Method m = ActivityOptions.class.getMethod("setLaunchBounds", android.graphics.Rect.class);
                    m.invoke(opts, bounds);
                } catch (Throwable ignore) {
                    // 老版本/被裁掉的 ROM 没有这个方法，退化成原来的行为
                }
                // 光给 bounds 不够：窗口模式还是 fullscreen 时，系统按"铺满屏幕"
                // 处理，bounds 直接被忽略（实测 task 仍是 [0,0][1280,720]）。
                // 必须同时把窗口模式指定成 freeform，才会真的按 bounds 摆。
                try {
                    Method m = ActivityOptions.class.getMethod(
                            "setLaunchWindowingMode", int.class);
                    m.invoke(opts, 5 /* WINDOWING_MODE_FREEFORM */);
                } catch (Throwable ignore) {
                }
            }
            Bundle b = opts.toBundle();

            Object r = startActivityMethod.invoke(iam,
                    null, pkg, intent, null, null, null, 0, 0, null, b);
            // 0 = START_SUCCESS
            return "OK " + r;
        } catch (Throwable t) {
            Throwable c = t;
            while (c.getCause() != null) c = c.getCause();
            return "ERR " + c.getClass().getSimpleName() + ": " + c.getMessage();
        }
    }

    private static float f(String[] p, int i) {
        return (p.length > i && !p[i].isEmpty()) ? Float.parseFloat(p[i]) : 0f;
    }

    private static void touch(int displayId, int action, float x, float y) throws Exception {
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) downTime = now;
        MotionEvent ev = MotionEvent.obtain(downTime, now, action, x, y, 0);
        try {
            setDisplayId.invoke(ev, displayId);
            // source 必须显式设成触摸屏：obtain(...) 默认 source=0（unknown），
            // 这条路的事件会被 InputDispatcher 直接丢掉 —— 表现就是 ok=true 但没反应。
            ev.setSource(4098 /* InputDevice.SOURCE_TOUCHSCREEN */);
            injectMethod.invoke(inputManager, ev, 1);
        } finally {
            ev.recycle();
        }
    }

    /** 注入线程：串行消费触摸流，保证事件顺序，同时不阻塞读 stdin 的循环。 */
    private static void startTouchLoop() {
        if (touchThread != null) return;
        synchronized (InputDaemon.class) {
            if (touchThread != null) return;
            touchQ = new java.util.concurrent.ArrayBlockingQueue<String>(256);
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (true) {
                        String s;
                        try {
                            s = touchQ.take();
                        } catch (InterruptedException e) {
                            continue;
                        }
                        try {
                            touchMulti(s);
                        } catch (Throwable e) {
                            android.util.Log.w("InputDaemonD", "TOUCH-FAIL " + e);
                        }
                    }
                }
            }, "touch-loop");
            t.setDaemon(true);
            touchThread = t;
            t.start();
        }
    }

    /**
     * 一帧多点触摸。
     *
     * 参数体：<displayId> <action> <downTime> <eventTime> <n> <id x y> × n
     *
     * 时间直接用宿主给的 uptimeMillis：同一台机器同一个时钟，原样带过来
     * 才能让应用算出手势的真实速度（fling、双击判定都依赖它），
     * 用 daemon 收包的时刻会把这些值全部压平。
     */
    private static void touchMulti(String body) throws Exception {
        String[] p = body.trim().split("\\s+");
        if (p.length < 5) return;
        int did = Integer.parseInt(p[0]);
        int action = Integer.parseInt(p[1]);
        long dt = Long.parseLong(p[2]);
        long et = Long.parseLong(p[3]);
        int n = Integer.parseInt(p[4]);
        if (n <= 0 || n > 10 || p.length < 5 + n * 3) return;

        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[n];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[n];
        for (int i = 0; i < n; i++) {
            int b = 5 + i * 3;
            MotionEvent.PointerProperties pp = new MotionEvent.PointerProperties();
            pp.id = Integer.parseInt(p[b]);
            pp.toolType = MotionEvent.TOOL_TYPE_FINGER;
            props[i] = pp;

            MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
            c.x = Float.parseFloat(p[b + 1]);
            c.y = Float.parseFloat(p[b + 2]);
            c.pressure = 1f;
            c.size = 1f;
            coords[i] = c;
        }

        MotionEvent ev = MotionEvent.obtain(dt, et, action, n, props, coords,
                0, 0, 1f, 1f, 0, 0, 4098 /* SOURCE_TOUCHSCREEN */, 0);
        try {
            setDisplayId.invoke(ev, did);
            long t0 = System.nanoTime();
            injectMethod.invoke(inputManager, ev, 1);
            long cost = System.nanoTime() - t0;
            long lag = SystemClock.uptimeMillis() - et;
            statTouch(cost, lag);
        } finally {
            ev.recycle();
        }
    }

    /** 触摸链路统计：每 120 帧打一行，够判断"慢"到底慢在哪一段。 */
    private static long statCost, statLag;
    private static int statN;

    private static synchronized void statTouch(long costNs, long lagMs) {
        statCost += costNs;
        statLag += lagMs;
        if (++statN < 120) return;
        android.util.Log.i("InputDaemonD", "TOUCH n=" + statN
                + " inject=" + (statCost / statN / 1000) + "us"
                + " lag=" + (statLag / statN) + "ms");
        statCost = 0;
        statLag = 0;
        statN = 0;
    }
}
