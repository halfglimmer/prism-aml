package com.prism.aml.common;

import java.util.List;

public record PageResult<T>(int page, int size, long total, List<T> records) {

    public static long offset(int page, int size) {
        return (page - 1L) * size;
    }
}
