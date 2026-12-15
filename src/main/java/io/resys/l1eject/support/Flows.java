package io.resys.l1eject.support;

import java.math.BigDecimal;

/** Comparisons for switch conditions whose two sides aren't numbers of one type: false when either side is null. */
public final class Flows {
  private Flows() {}

  /** `<`, `<=`, `>`, `>=`: numbers by value, other comparables of one class by compareTo; null is never smaller or greater. */
  public static boolean lt(Object left, Object right) { return left != null && right != null && compare(left, right) < 0; }
  public static boolean lte(Object left, Object right) { return left != null && right != null && compare(left, right) <= 0; }
  public static boolean gt(Object left, Object right) { return left != null && right != null && compare(left, right) > 0; }
  public static boolean gte(Object left, Object right) { return left != null && right != null && compare(left, right) >= 0; }

  @SuppressWarnings({ "unchecked", "rawtypes" })
  private static int compare(Object left, Object right) {
    if(left instanceof Number l && right instanceof Number r) {
      return new BigDecimal(l.toString()).compareTo(new BigDecimal(r.toString()));
    }
    if(left instanceof Comparable l && left.getClass() == right.getClass()) {
      return l.compareTo(right);
    }
    throw new IllegalStateException("Cannot compare: '" + left + "' and '" + right + "'!");
  }
}
