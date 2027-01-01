package com.zettab.ahms.treatment;

/** On which days of its period a plan line is given. The names are the values stored in the database. */
public enum PlanFrequency {
    DAILY, ALTERNATE_DAYS, TWICE_A_WEEK;

    private static final int WEEK = 7;
    /** The second of the two days: the 1st and 4th day of each week, so that both gaps are as even as possible. */
    private static final int SECOND_DAY = 3;

    /** @param offset days since the line's first day, which is always a therapy day */
    boolean isOn(int offset) {
        return switch (this) {
            case DAILY -> true;
            case ALTERNATE_DAYS -> offset % 2 == 0;
            case TWICE_A_WEEK -> offset % WEEK == 0 || offset % WEEK == SECOND_DAY;
        };
    }
}
