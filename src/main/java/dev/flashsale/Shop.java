package dev.flashsale;

import com.baomidou.mybatisplus.annotation.TableId;

public record Shop(@TableId Long id, String name, String address) {}
