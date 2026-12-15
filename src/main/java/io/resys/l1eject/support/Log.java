package io.resys.l1eject.support;

import lombok.Value;

/** One run of a flow step: the POJO it was given and the POJO it returned; `accepts` is null for a returns step. */
@Value
public class Log<A, R> {
  A accepts;
  R returns;
}
