package dev.voidcraft.adapter.vs.contact;

/**
 * One accepted host interval. Material work includes partial deformations.
 * The half-open receipt range contains only cells that failed in this interval.
 */
record StepResult(double spent, int passes, double materialWork, int firstReceipt, int receiptEnd) {
    StepResult afterRetries(int extra) {
        return new StepResult(spent, passes + extra, materialWork, firstReceipt, receiptEnd);
    }
}
