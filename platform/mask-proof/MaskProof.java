import com.logistics.platform.common.logging.MaskingConverter;

/**
 * 日志脱敏规则的独立验证程序（不连数据库、不起服务、不碰生产）。
 *
 * 用法：
 *   javac -cp "common/target/classes;<logback-classic.jar>;<slf4j-api.jar>" -d out MaskProof.java
 *   java  -cp "out;common/target/classes;<logback-classic.jar>;<slf4j-api.jar>" MaskProof
 */
public class MaskProof {

    private static int pass = 0;
    private static int fail = 0;

    public static void main(String[] args) {
        // ---- 手机号 ----
        check("手机号-普通", "用户 13812345678 注册成功", "用户 138****5678 注册成功");
        check("手机号-嵌在JSON里", "{\"phone\":\"13900001111\"}", "{\"phone\":\"139****1111\"}");
        check("手机号-不应误伤长数字", "订单号 2026102613812345678901", "订单号 2026102613812345678901");

        // ---- 身份证 ----
        check("身份证", "身份证 110101199001011234 已校验", "身份证 110101********1234 已校验");

        // ---- JWT ----
        check("JWT",
                "Authorization: eyJhbGciOiJIUzUxMiJ9.eyJzdWIiOiIxNiIsInJvbGVzIjoiVVNFUiJ9.abcdefghijklmnop",
                "Authorization: eyJ***");

        // ---- Bearer ----
        check("Bearer", "header Bearer abcdefghijklmnop123456", "header Bearer ***");

        // ---- 密码键值 ----
        check("密码-等号", "login password=Abc123!@# ok", "login password=*** ok");
        check("密码-JSON", "{\"password\":\"Abc123!@#\"}", "{\"password\":\"***\"}");

        // ---- 混合 ----
        check("混合",
                "注册 user=tom phone=13812345678 pwd=Secret123 token=eyJaaaabbbb.ccccdddd.eeeeffff",
                "注册 user=tom phone=138****5678 pwd=*** token=***");

        // ---- 空值安全 ----
        check("null", null, null);
        check("空串", "", "");

        System.out.println("---------------------------------------------");
        System.out.println("通过 " + pass + " 项，失败 " + fail + " 项");
        if (fail > 0) {
            System.exit(1);
        }
    }

    private static void check(String name, String input, String expect) {
        String actual = MaskingConverter.mask(input);
        boolean ok = (expect == null) ? (actual == null) : expect.equals(actual);
        if (ok) {
            pass++;
            System.out.println("[PASS] " + name);
            System.out.println("       输入: " + input);
            System.out.println("       输出: " + actual);
        } else {
            fail++;
            System.out.println("[FAIL] " + name);
            System.out.println("       输入: " + input);
            System.out.println("       期望: " + expect);
            System.out.println("       实际: " + actual);
        }
    }
}
