package io.resys.l1eject.support;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;

/**
 * What generated decision tables can't write inline: `qin[...]` topic matching and the conversions the engine applies
 * when a value arrives as text or as another number type. Copied next to the generated code; needs only the JDK.
 */
public final class Dt {
  private Dt() {}

  /**
   * STRING `qin[...]`: true when any pattern matches the value split at `/`; `*` is one segment, `#` one or more.
   * WARNING: a null value with a non-empty pattern list throws NullPointerException; no patterns never match.
   */
  public static boolean qin(String value, String... patterns) {
    for(final var pattern : patterns) {
      if(new Router(value.split("\\/"), pattern.split("\\/")).accept()) {
        return true;
      }
    }
    return false;
  }

  /**
   * A number column whose cell is no comparison or range is matched as text, like the engine's fallback:
   * a non-null number fails with ClassCastException, null passes through.
   */
  public static String asString(Object value) {
    return (String) value;
  }

  /** To String: text as is; numbers, booleans and characters by toString; null stays null. */
  public static String toStr(Object value) {
    if(value == null || value instanceof String) {
      return (String) value;
    }
    if(value instanceof Number || value instanceof Boolean || value instanceof Character) {
      return value.toString();
    }
    throw new IllegalArgumentException("Can't convert: '" + value + "' to String!");
  }

  /** To Boolean: text `true` / `false` in any case, numbers as non-zero; blank text and null give null. */
  public static Boolean toBool(Object value) {
    if(value == null || value instanceof Boolean) {
      return (Boolean) value;
    }
    if(value instanceof Number number) {
      return number.intValue() != 0;
    }
    if(value instanceof String text && !text.isBlank()) {
      if(text.trim().equalsIgnoreCase("true")) {
        return true;
      }
      if(text.trim().equalsIgnoreCase("false")) {
        return false;
      }
    } else if(value instanceof String) {
      return null;
    }
    throw new IllegalArgumentException("Can't convert: '" + value + "' to Boolean!");
  }

  /** To Integer: decimals truncated, text parsed trimmed; blank text and null give null. */
  public static Integer toInt(Object value) {
    if(value == null || value instanceof Integer) {
      return (Integer) value;
    }
    if(value instanceof Number number) {
      return number.intValue();
    }
    if(value instanceof String text) {
      return text.isBlank() ? null : Integer.parseInt(text.trim());
    }
    throw new IllegalArgumentException("Can't convert: '" + value + "' to Integer!");
  }

  /** To Long: decimals truncated, text parsed trimmed; blank text and null give null. */
  public static Long toLong(Object value) {
    if(value == null || value instanceof Long) {
      return (Long) value;
    }
    if(value instanceof Number number) {
      return number.longValue();
    }
    if(value instanceof String text) {
      return text.isBlank() ? null : Long.parseLong(text.trim());
    }
    throw new IllegalArgumentException("Can't convert: '" + value + "' to Long!");
  }

  /** To BigDecimal: numbers by their text, text parsed trimmed; blank text and null give null. */
  public static BigDecimal toDecimal(Object value) {
    if(value == null || value instanceof BigDecimal) {
      return (BigDecimal) value;
    }
    if(value instanceof Number) {
      return new BigDecimal(value.toString());
    }
    if(value instanceof String text) {
      return text.isBlank() ? null : new BigDecimal(text.trim());
    }
    throw new IllegalArgumentException("Can't convert: '" + value + "' to BigDecimal!");
  }

  /** To LocalDate: a LocalDate as is, anything else as text of which the first 10 characters are parsed. */
  public static LocalDate toDate(Object value) {
    if(value == null || value instanceof LocalDate) {
      return (LocalDate) value;
    }
    final var text = toStr(value);
    return LocalDate.parse(text.length() > 10 ? text.substring(0, 10) : text);
  }

  /** To LocalDateTime: a LocalDateTime as is, text parsed with its offset keeping the wall-clock time of that offset. */
  public static LocalDateTime toDateTime(Object value) {
    if(value == null || value instanceof LocalDateTime) {
      return (LocalDateTime) value;
    }
    return ZonedDateTime.parse(toStr(value)).toLocalDateTime();
  }

  // Copy of the engine's topic matcher: `#` matches one or more segments and never backtracks.
  private static class Router {
    private final String[] queueName;
    private final String[] routingKey;
    private int queueIndex = 0;
    private int routingIndex = 0;

    private Router(String[] queueName, String[] routingKey) {
      this.queueName = queueName;
      this.routingKey = routingKey;
    }

    private boolean accept() {
      if(queueName.length == 0 || routingKey.length == 0) {
        throw new IllegalArgumentException("queueName and routingKey must contain at least one non empty name");
      }
      while(this.queueIndex < this.queueName.length) {
        final var queue = visitQueue();
        final var routing = visitRoutingKey();
        final var isMatch = visitMatching(queue, routing);
        final var isMoreInQueue = this.queueIndex < this.queueName.length;
        final var isMoreInRouting = this.routingIndex < this.routingKey.length;
        if(!isMatch) {
          return false;
        }
        if(!isMoreInQueue && !isMoreInRouting) {
          return true;
        }
        if(isMoreInQueue && !isMoreInRouting && routing.equals("#")) {
          return true;
        }
        if(isMoreInQueue && !isMoreInRouting) {
          return false;
        }
      }
      return false;
    }

    private boolean visitMatching(String queue, String routing) {
      if(routing.equals("#")) {
        return visitHashMatching();
      }
      if(routing.equals("*")) {
        return true;
      }
      return queue.equalsIgnoreCase(routing);
    }

    private boolean visitHashMatching() {
      final var nextRoutingKey = visitRoutingKey();
      if(nextRoutingKey == null) {
        return true;
      }
      String nextQueueName;
      boolean isNextMatch = false;
      while((nextQueueName = visitQueue()) != null) {
        if(isNextMatch = visitMatching(nextQueueName, nextRoutingKey)) {
          break;
        }
      }
      return isNextMatch;
    }

    private String visitQueue() {
      return queueName.length <= queueIndex ? null : queueName[queueIndex++];
    }

    private String visitRoutingKey() {
      return routingKey.length <= routingIndex ? null : routingKey[routingIndex++];
    }
  }
}
