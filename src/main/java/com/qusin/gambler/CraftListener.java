package com.qusin.gambler;

import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import java.util.List;

final class CraftListener implements Listener {
    private final Items items;

    CraftListener(Items items) { this.items = items; }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        for (String k : List.of("r_flesh", "r_gambler", "r_boom"))
            e.getPlayer().undiscoverRecipe(new org.bukkit.NamespacedKey(items.flesh.getNamespace(), k));
    }

    // Công thức ẩn: chế xong cũng không được ghi vào sách công thức
    @EventHandler
    public void onDiscover(org.bukkit.event.player.PlayerRecipeDiscoverEvent e) {
        if (e.getRecipe().getNamespace().equals(items.flesh.getNamespace())) e.setCancelled(true);
    }

    // Không cho ép thịt đã cường hoá thêm lần nữa
    @EventHandler
    public void onCraft(PrepareItemCraftEvent e) {
        if (!(e.getRecipe() instanceof ShapedRecipe r) || !r.getKey().getKey().equals("r_flesh")) return;
        for (ItemStack i : e.getInventory().getMatrix())
            if (Items.has(i, items.flesh)) e.getInventory().setResult(null);
    }

    @EventHandler
    public void onEat(PlayerItemConsumeEvent e) {
        if (Items.has(e.getItem(), items.flesh)) e.setCancelled(true);
    }

    @EventHandler
    public void onAnvil(PrepareAnvilEvent e) {
        ItemStack left = e.getInventory().getItem(0), book = e.getInventory().getItem(1);
        if (left == null || book == null) return;
        boolean bow = left.getType() == Material.BOW;
        boolean sword = left.getType().name().endsWith("_SWORD");
        ItemStack out = left.clone();
        if (Items.has(book, items.bookGambler) && (bow || sword) && !Items.has(left, items.gambler))
            items.enchant(out, items.gambler, "Con Bạc");
        else if (Items.has(book, items.bookBoom) && bow && !Items.has(left, items.boom))
            items.enchant(out, items.boom, "Nổ");
        else return;
        e.setResult(out);
        e.getView().setRepairCost(5);
    }
}
