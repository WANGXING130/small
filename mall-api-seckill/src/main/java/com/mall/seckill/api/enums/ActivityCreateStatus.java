package com.mall.seckill.api.enums;

/**
 * 秒杀活动创建状态。
 *
 * <p>0 创建中；1 已激活；2 需人工处理；3 已中止创建；4 中止中（释放库存阶段）。</p>
 */
public enum ActivityCreateStatus {

    CREATING(0),
    ACTIVE(1),
    MANUAL_REVIEW(2),
    ABORTED(3),
    ABORTING(4);

    private final int code;

    ActivityCreateStatus(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static ActivityCreateStatus fromCode(int code) {
        for (ActivityCreateStatus value : values()) {
            if (value.code == code) {
                return value;
            }
        }
        throw new IllegalArgumentException("unknown activity create status: " + code);
    }

    /**
     * 兼容管理端查询参数：支持枚举名、FAILED_MANUAL 别名和数字 code。
     */
    public static ActivityCreateStatus parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        if ("FAILED_MANUAL".equalsIgnoreCase(value)) {
            return MANUAL_REVIEW;
        }
        if (value.chars().allMatch(Character::isDigit)) {
            return fromCode(Integer.parseInt(value));
        }
        return valueOf(value.toUpperCase());
    }
}
