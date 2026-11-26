package com.logistics.user.service;

import com.logistics.platform.common.BizException;
import com.logistics.platform.common.ErrorCode;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.geom.AffineTransform;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 图形验证码服务（登录 / 注册 / 管理端登录）。
 *
 * <p>设计要点：
 * <ul>
 *   <li><b>一次性</b>：{@link #verify} 无论校验成功还是失败都会把该 id 从存储中移除，
 *       保证同一个验证码不能被反复尝试 —— 否则攻击者只需拿到一张图就能无限次爆破密码。</li>
 *   <li><b>短时效</b>：默认 120 秒过期，过期即作废。</li>
 *   <li><b>无状态依赖</b>：存在本机 ConcurrentHashMap（单实例部署），
 *       过期清理用惰性淘汰，不引入额外中间件，也不给定时任务增加负担。</li>
 *   <li><b>字符集避坑</b>：剔除 0/O/1/I/L 等易混淆字符，降低正常用户输错率。</li>
 * </ul>
 *
 * <p>为什么不用第三方验证码组件：本项目要求离线可构建、不额外引入依赖，
 * 且 JDK 自带的 java.awt + ImageIO 足以生成干扰线与噪点，安全强度满足毕业设计场景。
 */
@Component
public class CaptchaService {

    /** 剔除易混淆字符（0 O 1 I L），只保留辨识度高的 31 个。 */
    private static final char[] ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789".toCharArray();
    private static final SecureRandom RND = new SecureRandom();
    private static final long TTL_MS = 120_000L;
    private static final int CODE_LEN = 4;

    static {
        // 服务器无图形环境，必须显式开启 headless，否则 AWT 初始化可能抛 HeadlessException
        System.setProperty("java.awt.headless", "true");
    }

    private final Map<String, Entry> store = new ConcurrentHashMap<>();

    private static final class Entry {
        final String code;
        final long expireAt;

        Entry(String code, long expireAt) {
            this.code = code;
            this.expireAt = expireAt;
        }
    }

    /** 对外返回的验证码载荷：id + 图片 data URI。 */
    public record Captcha(String id, String image, long expireSeconds) {
    }

    /** 生成一张新验证码（图片以 base64 data URI 返回，前端直接放 <img src>）。 */
    public Captcha newCaptcha() {
        evictExpired();
        StringBuilder sb = new StringBuilder(CODE_LEN);
        for (int i = 0; i < CODE_LEN; i++) {
            sb.append(ALPHABET[RND.nextInt(ALPHABET.length)]);
        }
        String code = sb.toString();
        String id = UUID.randomUUID().toString().replace("-", "");
        store.put(id, new Entry(code, System.currentTimeMillis() + TTL_MS));
        return new Captcha(id, toDataUri(render(code)), TTL_MS / 1000);
    }

    /**
     * 校验并立即销毁该验证码（一次性）。
     *
     * @return true 表示校验通过
     */
    public boolean verify(String id, String code) {
        if (id == null || id.isBlank() || code == null || code.isBlank()) {
            return false;
        }
        // 先移除再比对：哪怕这次输错，这张图也作废，杜绝同一张图反复尝试
        Entry entry = store.remove(id);
        if (entry == null) {
            return false;
        }
        if (entry.expireAt < System.currentTimeMillis()) {
            return false;
        }
        return entry.code.equalsIgnoreCase(code.trim());
    }

    /** 惰性清理：每次生成新验证码时顺手淘汰过期条目，避免内存无限增长。 */
    private void evictExpired() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, Entry>> it = store.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue().expireAt < now) {
                it.remove();
            }
        }
    }

    private BufferedImage render(String code) {
        int w = 132;
        int h = 44;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            // 底色与前端登录卡片同色系，视觉统一
            g.setColor(new Color(15, 24, 48));
            g.fillRect(0, 0, w, h);

            // 干扰线
            for (int i = 0; i < 6; i++) {
                g.setColor(new Color(60 + RND.nextInt(80), 90 + RND.nextInt(90), 130 + RND.nextInt(90)));
                g.setStroke(new BasicStroke(1.2f));
                g.drawLine(RND.nextInt(w), RND.nextInt(h), RND.nextInt(w), RND.nextInt(h));
            }
            // 噪点
            for (int i = 0; i < 60; i++) {
                g.setColor(new Color(70 + RND.nextInt(120), 110 + RND.nextInt(110), 160 + RND.nextInt(95)));
                g.fillOval(RND.nextInt(w), RND.nextInt(h), 2, 2);
            }
            // 字符：逐字轻微旋转 + 随机纵向偏移，抗简单 OCR
            int x = 14;
            for (char ch : code.toCharArray()) {
                AffineTransform old = g.getTransform();
                g.rotate((RND.nextDouble() - 0.5) * 0.5, x, h / 2.0);
                g.setFont(new Font("SansSerif", Font.BOLD, 26 + RND.nextInt(4)));
                g.setColor(new Color(150 + RND.nextInt(105), 200 + RND.nextInt(55), 255));
                g.drawString(String.valueOf(ch), x, 30 + RND.nextInt(8) - 4);
                g.setTransform(old);
                x += 27;
            }
        } finally {
            g.dispose();
        }
        return img;
    }

    private String toDataUri(BufferedImage img) {
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            ImageIO.write(img, "png", bos);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(bos.toByteArray());
        } catch (IOException e) {
            throw new BizException(ErrorCode.SYSTEM_ERROR, "验证码生成失败");
        }
    }
}
