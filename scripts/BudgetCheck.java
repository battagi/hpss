package com.hps.powerconnect;

public class BudgetCheck {
  public static void main(String[] args) {
    long start = 120000L;
    for (var algorithm : RateBudget.Algorithm.values()) {
      var state = RateBudget.State.empty();
      long period = algorithm == RateBudget.Algorithm.LEAKY_BUCKET ? 600 : 60000;
      for (int i = 0; i < 6; i++) {
        var d = RateBudget.decide(algorithm, 6, period, state, start);
        if (!d.allowed()) throw new AssertionError(algorithm);
        if (d.waitMs() != 0) throw new AssertionError("Accepted calls must not wait.");
        state = d.state();
      }
      if (RateBudget.decide(algorithm, 6, period, state, start).allowed()) throw new AssertionError(algorithm);
      long release = switch (algorithm) {
        case TOKEN_BUCKET -> 10000;
        case LEAKY_BUCKET -> 100;
        default -> 60000;
      };
      if (RateBudget.decide(algorithm, 6, period, state, start + release - 1).allowed()) throw new AssertionError(algorithm);
      if (!RateBudget.decide(algorithm, 6, period, state, start + release).allowed()) throw new AssertionError(algorithm);
      System.out.println(algorithm + " passed");
    }
  }
}
