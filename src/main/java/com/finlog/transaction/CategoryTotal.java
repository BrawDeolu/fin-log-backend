package com.finlog.transaction;

import java.math.BigDecimal;

/** Sum and count of a user's transactions for one kind + category over a time range. */
public interface CategoryTotal {

    String getKind();

    String getCategory();

    BigDecimal getTotal();

    long getCount();
}
