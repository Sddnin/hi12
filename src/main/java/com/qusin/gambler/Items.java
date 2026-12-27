package com.qusin.gambler;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataHolder;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import java.util.ArrayList;
import java.util.List;

final class Items {
    final NamespacedKey flesh, gambler, boom, bookGambler, bookBoom;

    Items(Plugin p) {
        flesh = new NamespacedKey(p, "flesh");
        gambler = new NamespacedKey(p, "gambler");
        boom = new NamespacedKey(p, "boom");
        bookGambler = new NamespacedKey(p, "book_gambler");
        bookBoom = new NamespacedKey(p, "book_boom");
    }

    static boolean has(PersistentDataHolder h, NamespacedKey k) {
        return h != null && h.getPersistentDataContainer().has(k);
    }

    static boolean has(ItemStack i, NamespacedKey k) {
        return i != null && i.hasItemMeta() && has(i.getItemMeta(), k);
    }

    static void tag(PersistentDataHolder h, NamespacedKey k) {
        h.getPersistentDataContainer().set(k, PersistentDataType.BYTE, (byte) 1);
    }

    static Component text(String s, NamedTextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private ItemStack make(Material m, NamespacedKey k, String name, NamedTextColor c, String desc) {
        ItemStack i = new ItemStack(m);
        ItemMeta meta = i.getItemMeta();
        meta.displayName(text(name, c));
        meta.lore(List.of(text(desc, NamedTextColor.GRAY)));
        meta.setEnchantmentGlintOverride(true);
        tag(meta, k);
        i.setItemMeta(meta);
        return i;
    }

    ItemStack flesh() {
        return make(Material.ROTTEN_FLESH, flesh, "Thịt thối cường hoá", NamedTextColor.GREEN, "Nguyên liệu làm sách");
    }

    ItemStack gamblerBook() {
        return make(Material.ENCHANTED_BOOK, bookGambler, "Sách Con Bạc", NamedTextColor.GOLD, "Ghép với kiếm/cung trên đe");
    }

    ItemStack boomBook() {
        return make(Material.ENCHANTED_BOOK, bookBoom, "Sách Nổ", NamedTextColor.RED, "Ghép với cung trên đe");
    }

    void enchant(ItemStack item, NamespacedKey k, String name) {
        ItemMeta meta = item.getItemMeta();
        List<Component> lore = meta.hasLore() ? new ArrayList<>(meta.lore()) : new ArrayList<>();
        lore.add(text(name, NamedTextColor.GOLD));
        meta.lore(lore);
        meta.setEnchantmentGlintOverride(true);
        tag(meta, k);
        item.setItemMeta(meta);
    }
}
