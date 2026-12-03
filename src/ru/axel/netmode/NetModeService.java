package ru.axel.netmode;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * Runs inside a process started by Shizuku with the shell UID, so `cmd phone ...`
 * behaves exactly like the same command executed through `adb shell`.
 */
public class NetModeService extends INetMode.Stub {

    public NetModeService() {
    }

    @Override
    public void destroy() {
        System.exit(0);
    }

    @Override
    public String run(String command) {
        StringBuilder sb = new StringBuilder();
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"sh", "-c", command});
            sb.append(read(p.getInputStream()));
            sb.append(read(p.getErrorStream()));
            int code = p.waitFor();
            sb.append("\nexit=").append(code);
        } catch (Throwable t) {
            sb.append("error: ").append(t);
        }
        return sb.toString();
    }

    private static String read(InputStream in) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return bos.toString("UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }
}
