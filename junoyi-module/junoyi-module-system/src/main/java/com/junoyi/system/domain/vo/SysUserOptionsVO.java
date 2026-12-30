package com.junoyi.system.domain.vo;

import lombok.Data;

/** 用户选择器选项。只暴露展示和提交选择所需的字段。 */
@Data
public class SysUserOptionsVO {
    private Long userId;
    private String userName;
    private String nickName;
    private String avatar;
}
