package com.qusin.gambler;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.plugin.java.JavaPlugin;

public final class GamblerBook extends JavaPlugin {
    @Override
    public void onEnable() {
        saveDefaultConfig();
        Items items = new Items(this);

        ShapedRecipe flesh = new ShapedRecipe(new NamespacedKey(this, "r_flesh"), items.flesh());
        flesh.shape("FFF", "FFF", "FFF");
        flesh.setIngredient('F', Material.ROTTEN_FLESH);
        getServer().addRecipe(flesh);

        RecipeChoice strong = new RecipeChoice.ExactChoice(items.flesh());
        ShapedRecipe gambler = new ShapedRecipe(new NamespacedKey(this, "r_gambler"), items.gamblerBook());
        gambler.shape("EEE");
        gambler.setIngredient('E', strong);
        getServer().addRecipe(gambler);

        ShapedRecipe boom = new ShapedRecipe(new NamespacedKey(this, "r_boom"), items.boomBook());
        boom.shape("EEE", "EEE");
        boom.setIngredient('E', strong);
        getServer().addRecipe(boom);

        getServer().getPluginManager().registerEvents(new CraftListener(items), this);
        getServer().getPluginManager().registerEvents(new CombatListener(this, items), this);
        this.items = items;

        // Công thức ẩn: thu lại của người đang online nếu đã lỡ mở khoá
        for (Player p : getServer().getOnlinePlayers())
            for (String k : new String[]{"r_flesh", "r_gambler", "r_boom"})
                p.undiscoverRecipe(new NamespacedKey(this, k));
    }

    private Items items;

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] args) {
        if (!(s instanceof Player p) || args.length != 1) return false;
        ItemStack i = switch (args[0]) {
            case "thit" -> items.flesh();
            case "sach" -> items.gamblerBook();
            case "no" -> items.boomBook();
            default -> null;
        };
        if (i == null) return false;
        p.getInventory().addItem(i);
        return true;
    }
}
