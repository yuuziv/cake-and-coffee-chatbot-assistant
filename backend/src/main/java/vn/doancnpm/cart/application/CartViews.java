package vn.doancnpm.cart.application;

import java.util.*;
import vn.doancnpm.cart.domain.CartSelection;

public final class CartViews {
    private CartViews() {}
    public record Pricing(String productName,String variantName,String basePriceVnd,String surchargeVnd,String unitPriceVnd,String lineTotalVnd) {}
    public record Line(UUID lineId,UUID variantId,int quantity,CartSelection selection,Pricing lastValidatedPricing,Pricing currentPricing,UUID productId) {}
    public record Issue(UUID lineId,String code) {}
    public record View(UUID cartId,String version,String state,List<Line> lines,List<Issue> issues,
                       String currentSubtotalVnd,String availabilityStatus,View pendingGuestCart) {
        public View pending(View source) { return new View(cartId,version,state,lines,issues,currentSubtotalVnd,availabilityStatus,source); }
    }
}
