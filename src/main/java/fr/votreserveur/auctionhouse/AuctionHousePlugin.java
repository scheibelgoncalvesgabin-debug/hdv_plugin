package fr.votreserveur.auctionhouse;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.text.DecimalFormat;
import java.text.SimpleDateFormat;
import java.util.*;

public class AuctionHousePlugin extends JavaPlugin implements Listener {

    private Economy economy;
    private File dataFile;
    private FileConfiguration data;
    private final DecimalFormat df = new DecimalFormat("#,###.##");
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("dd/MM/yyyy HH:mm");

    private Map<UUID, List<AuctionItem>> activeListings = new HashMap<>();
    private Map<UUID, List<AuctionItem>> purchaseHistory = new HashMap<>();
    private Map<UUID, PendingPurchase> pendingPurchases = new HashMap<>();
    private Map<UUID, ItemStack> pendingSellItems = new HashMap<>();

    @Override
    public void onEnable() {
        if (!setupEconomy()) {
            getLogger().severe("§c[HôtelDesVentes] Vault introuvable ! Désactivation du plugin.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        getServer().getPluginManager().registerEvents(this, this);
        setupDataFile();
        loadData();

        getLogger().info("§a[HôtelDesVentes] Plugin activé avec succès !");
    }

    @Override
    public void onDisable() {
        saveData();
        getLogger().info("§c[HôtelDesVentes] Plugin désactivé.");
    }

    private boolean setupEconomy() {
        if (getServer().getPluginManager().getPlugin("Vault") == null) {
            return false;
        }
        RegisteredServiceProvider<Economy> rsp = getServer().getServicesManager().getRegistration(Economy.class);
        if (rsp == null) {
            return false;
        }
        economy = rsp.getProvider();
        return economy != null;
    }

    private void setupDataFile() {
        dataFile = new File(getDataFolder(), "ventes.yml");
        if (!dataFile.exists()) {
            dataFile.getParentFile().mkdirs();
            try {
                dataFile.createNewFile();
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        data = YamlConfiguration.loadConfiguration(dataFile);
    }

    private void saveData() {
        try {
            data.set("ventes", null);
            for (Map.Entry<UUID, List<AuctionItem>> entry : activeListings.entrySet()) {
                String path = "ventes." + entry.getKey().toString();
                List<Map<String, Object>> items = new ArrayList<>();
                for (AuctionItem item : entry.getValue()) {
                    items.add(item.serialize());
                }
                data.set(path, items);
            }

            data.set("historique", null);
            for (Map.Entry<UUID, List<AuctionItem>> entry : purchaseHistory.entrySet()) {
                String path = "historique." + entry.getKey().toString();
                List<Map<String, Object>> items = new ArrayList<>();
                for (AuctionItem item : entry.getValue()) {
                    items.add(item.serialize());
                }
                data.set(path, items);
            }

            data.save(dataFile);
        } catch (IOException e) {
            getLogger().severe("Erreur lors de la sauvegarde: " + e.getMessage());
        }
    }

    private void loadData() {
        if (data.getConfigurationSection("ventes") != null) {
            for (String key : data.getConfigurationSection("ventes").getKeys(false)) {
                UUID uuid = UUID.fromString(key);
                List<AuctionItem> items = new ArrayList<>();
                for (Map<?, ?> map : data.getMapList("ventes." + key)) {
                    items.add(AuctionItem.deserialize((Map<String, Object>) map));
                }
                activeListings.put(uuid, items);
            }
        }

        if (data.getConfigurationSection("historique") != null) {
            for (String key : data.getConfigurationSection("historique").getKeys(false)) {
                UUID uuid = UUID.fromString(key);
                List<AuctionItem> items = new ArrayList<>();
                for (Map<?, ?> map : data.getMapList("historique." + key)) {
                    items.add(AuctionItem.deserialize((Map<String, Object>) map));
                }
                purchaseHistory.put(uuid, items);
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("§cCette commande est réservée aux joueurs !");
            return true;
        }

        Player player = (Player) sender;

        if (command.getName().equalsIgnoreCase("ah")) {
            if (args.length == 0) {
                openMainMenu(player);
                player.playSound(player.getLocation(), Sound.BLOCK_CHEST_OPEN, 1.0f, 1.0f);
                return true;
            }

            if (args.length >= 2 && args[0].equalsIgnoreCase("sell")) {
                ItemStack handItem = player.getInventory().getItemInMainHand();

                if (handItem == null || handItem.getType() == Material.AIR) {
                    player.sendMessage("§c§l✖ §cVous devez tenir un objet en main pour le vendre !");
                    player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
                    return true;
                }

                try {
                    double price = Double.parseDouble(args[1].replace(",", "."));

                    if (price <= 0) {
                        player.sendMessage("§c§l✖ §cLe prix doit être supérieur à 0 !");
                        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
                        return true;
                    }

                    if (price > 1000000) {
                        player.sendMessage("§c§l✖ §cLe prix ne peut pas dépasser 1,000,000 $ !");
                        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
                        return true;
                    }

                    AuctionItem auctionItem = new AuctionItem(UUID.randomUUID(), player.getUniqueId(),
                            handItem.clone(), price, System.currentTimeMillis());

                    activeListings.computeIfAbsent(player.getUniqueId(), k -> new ArrayList<>()).add(auctionItem);
                    player.getInventory().setItemInMainHand(null);

                    player.sendMessage("§a§l✔ §aVotre objet a été mis en vente pour §e" + df.format(price) + " §7$§a !");
                    player.sendMessage("§7Tous les joueurs peuvent maintenant le voir et l'acheter !");
                    player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.2f);
                    saveData();

                } catch (NumberFormatException e) {
                    player.sendMessage("§c§l✖ §cPrix invalide ! Utilisez un nombre.");
                    player.sendMessage("§7Exemple: §e/ah sell 57");
                    player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
                }

                return true;
            }

            player.sendMessage("§8§m                                              ");
            player.sendMessage("§6§l✦ §e§lCOMMANDES HÔTEL DES VENTES §6§l✦");
            player.sendMessage("");
            player.sendMessage("§e/ah §8▸ §7Ouvrir le menu principal");
            player.sendMessage("§e/ah sell <prix> §8▸ §7Vendre l'objet en main");
            player.sendMessage("§7Exemple: §e/ah sell 57");
            player.sendMessage("§8§m                                              ");
            return true;
        }

        return false;
    }

    private void openMainMenu(Player player) {
        Inventory inv = Bukkit.createInventory(null, 27, "§6§l✦ §e§lHÔTEL DES VENTES §6§l✦");

        ItemStack browse = createGuiItem(Material.ENDER_CHEST, "§a§l⚡ Parcourir les Ventes",
                "§8▸ §7Découvrez tous les objets",
                "§8▸ §7disponibles à l'achat",
                "",
                "§e§l➜ Clic gauche §7pour explorer",
                "§7",
                "§6✦ §eObjets en vente: §f" + getTotalListings());
        inv.setItem(11, browse);

        ItemStack sell = createGuiItem(Material.GOLD_INGOT, "§6§l⭐ Vendre un Objet",
                "§8▸ §7Choisissez votre prix librement",
                "§8▸ §7dans le chat après avoir cliqué",
                "",
                "§e§l➜ Clic gauche §7pour vendre",
                "§7",
                "§e💡 Astuce: §7/ah sell <prix>",
                "§7Exemple: §e/ah sell 57");
        inv.setItem(13, sell);

        List<AuctionItem> playerSales = activeListings.getOrDefault(player.getUniqueId(), new ArrayList<>());
        ItemStack mySales = createGuiItem(Material.WRITABLE_BOOK, "§b§l📋 Mes Ventes Actives",
                "§8▸ §7Gérez vos objets en vente",
                "§8▸ §7Modifiez ou annulez vos ventes",
                "",
                "§e§l➜ Clic gauche §7pour gérer",
                "§7",
                "§b✦ §3Vos ventes actives: §f" + playerSales.size());
        inv.setItem(15, mySales);

        List<AuctionItem> playerPurchases = purchaseHistory.getOrDefault(player.getUniqueId(), new ArrayList<>());
        ItemStack myPurchases = createGuiItem(Material.CHEST, "§d§l🎁 Récupérer mes Achats",
                "§8▸ §7Récupérez les objets que",
                "§8▸ §7vous avez achetés",
                "",
                "§e§l➜ Clic gauche §7pour collecter",
                "§7",
                "§d✦ §5Achats en attente: §f" + playerPurchases.size());
        inv.setItem(22, myPurchases);

        ItemStack glass1 = createGuiItem(Material.PURPLE_STAINED_GLASS_PANE, "§d§l✦");
        ItemStack glass2 = createGuiItem(Material.MAGENTA_STAINED_GLASS_PANE, "§d§l✦");
        ItemStack glass3 = createGuiItem(Material.PINK_STAINED_GLASS_PANE, "§d§l✦");

        inv.setItem(0, glass1);
        inv.setItem(1, glass2);
        inv.setItem(2, glass3);
        inv.setItem(3, glass1);
        inv.setItem(5, glass1);
        inv.setItem(6, glass3);
        inv.setItem(7, glass2);
        inv.setItem(8, glass1);
        inv.setItem(9, glass2);
        inv.setItem(17, glass2);
        inv.setItem(18, glass3);
        inv.setItem(19, glass1);
        inv.setItem(20, glass2);
        inv.setItem(21, glass3);
        inv.setItem(23, glass3);
        inv.setItem(24, glass2);
        inv.setItem(25, glass1);
        inv.setItem(26, glass3);

        double balance = economy.getBalance(player);
        ItemStack info = createGuiItem(Material.EMERALD, "§2§l💰 Votre Solde",
                "§a§l" + df.format(balance) + " §7$",
                "",
                "§8▸ §7Achetez et vendez pour",
                "§8▸ §7augmenter votre fortune !",
                "",
                "§7Statut: " + (balance >= 1000 ? "§a§l✓ Riche" : balance >= 100 ? "§e§l⚡ Actif" : "§c§l⚠ Débutant"));
        inv.setItem(4, info);

        player.openInventory(inv);
    }

    private void openBrowseMenu(Player player) {
        Inventory inv = Bukkit.createInventory(null, 54, "§6§l✦ §e§lMARCHÉ GLOBAL §6§l✦");

        int slot = 0;
        for (Map.Entry<UUID, List<AuctionItem>> entry : activeListings.entrySet()) {
            for (AuctionItem auctionItem : entry.getValue()) {
                if (slot >= 45) break;

                ItemStack display = auctionItem.getItem().clone();
                ItemMeta meta = display.getItemMeta();
                List<String> lore = meta.hasLore() ? meta.getLore() : new ArrayList<>();
                lore.add("");
                lore.add("§8§m                                    ");
                lore.add("§6§l💎 PRIX: §e§l" + df.format(auctionItem.getPrice()) + " §7$");
                lore.add("§7📦 Vendeur: §f" + Bukkit.getOfflinePlayer(auctionItem.getSeller()).getName());
                lore.add("§7🕐 Mis en vente: §f" + dateFormat.format(new Date(auctionItem.getTimestamp())));
                lore.add("§7📊 Quantité: §fx" + display.getAmount());
                lore.add("");

                boolean canAfford = economy.getBalance(player) >= auctionItem.getPrice();
                boolean isOwner = auctionItem.getSeller().equals(player.getUniqueId());

                if (isOwner) {
                    lore.add("§c§l⚠ C'est votre propre vente !");
                } else if (canAfford) {
                    lore.add("§a§l✔ CLIC GAUCHE §8▸ §7Acheter");
                } else {
                    lore.add("§c§l✖ Fonds insuffisants");
                    lore.add("§7Il vous manque: §c" + df.format(auctionItem.getPrice() - economy.getBalance(player)) + " §7$");
                }

                lore.add("§8§m                                    ");
                meta.setLore(lore);
                display.setItemMeta(meta);

                inv.setItem(slot++, display);
            }
        }

        ItemStack marketInfo = createGuiItem(Material.BOOK, "§e§l📊 Statistiques du Marché",
                "§7Total d'objets: §f" + getTotalListings(),
                "§7Vendeurs actifs: §f" + activeListings.size(),
                "",
                "§8▸ §7Actualisé en temps réel");
        inv.setItem(45, marketInfo);

        ItemStack refresh = createGuiItem(Material.LIME_DYE, "§a§l↻ Actualiser",
                "§7Rafraîchir les ventes",
                "",
                "§e§l➜ Clic gauche §7pour actualiser");
        inv.setItem(48, refresh);

        ItemStack back = createGuiItem(Material.ARROW, "§c§l← Retour",
                "§7Retour au menu principal",
                "",
                "§e§l➜ Clic gauche §7pour revenir");
        inv.setItem(49, back);

        player.openInventory(inv);
    }

    private void openConfirmPurchase(Player player, AuctionItem item) {
        Inventory inv = Bukkit.createInventory(null, 27, "§a§l✦ §2§lCONFIRMATION §a§l✦");

        ItemStack display = item.getItem().clone();
        ItemMeta meta = display.getItemMeta();
        List<String> lore = new ArrayList<>();
        lore.add("");
        lore.add("§8§m                                    ");
        lore.add("§6§l💎 PRIX TOTAL: §e§l" + df.format(item.getPrice()) + " §7$");
        lore.add("§7📦 Vendeur: §f" + Bukkit.getOfflinePlayer(item.getSeller()).getName());
        lore.add("§7📊 Quantité: §fx" + display.getAmount());
        lore.add("");
        lore.add("§a§l✔ Confirmez votre achat ci-dessous");
        lore.add("§8§m                                    ");
        meta.setLore(lore);
        display.setItemMeta(meta);
        inv.setItem(13, display);

        ItemStack confirm = createGuiItem(Material.LIME_WOOL, "§a§l✔ CONFIRMER L'ACHAT",
                "§7Votre solde actuel: §a" + df.format(economy.getBalance(player)) + " §7$",
                "§7Solde après achat: §e" + df.format(economy.getBalance(player) - item.getPrice()) + " §7$",
                "",
                "§e§l➜ Clic gauche §7pour confirmer");
        inv.setItem(11, confirm);

        ItemStack cancel = createGuiItem(Material.RED_WOOL, "§c§l✖ ANNULER",
                "§7Retour au marché",
                "",
                "§e§l➜ Clic gauche §7pour annuler");
        inv.setItem(15, cancel);

        ItemStack glass = createGuiItem(Material.YELLOW_STAINED_GLASS_PANE, "§e§l✦");
        for (int i : new int[]{0,1,2,3,4,5,6,7,8,9,10,12,14,16,17,18,19,20,21,22,23,24,25,26}) {
            inv.setItem(i, glass);
        }

        pendingPurchases.put(player.getUniqueId(), new PendingPurchase(item, 0));

        player.openInventory(inv);
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.5f);
    }

    private void openSellMenu(Player player) {
        ItemStack handItem = player.getInventory().getItemInMainHand();

        if (handItem == null || handItem.getType() == Material.AIR) {
            player.sendMessage("§c§l✖ §cVous devez tenir un objet en main pour le vendre !");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            player.closeInventory();
            return;
        }

        pendingSellItems.put(player.getUniqueId(), handItem.clone());

        player.closeInventory();
        player.sendMessage("§8§m                                              ");
        player.sendMessage("§6§l✦ §e§lVENTE D'OBJET §6§l✦");
        player.sendMessage("");
        player.sendMessage("§7Objet à vendre: §f" + (handItem.getItemMeta().hasDisplayName() ?
                handItem.getItemMeta().getDisplayName() : handItem.getType().name()) + " §7x" + handItem.getAmount());
        player.sendMessage("");
        player.sendMessage("§e§l➜ §eEntrez le prix de vente dans le chat");
        player.sendMessage("§7Exemple: §a57 §7ou §a1250.50");
        player.sendMessage("");
        player.sendMessage("§c§l✖ §cTapez §4annuler §cpour annuler");
        player.sendMessage("§8§m                                              ");
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.5f);
    }

    @EventHandler
    public void onPlayerChat(AsyncPlayerChatEvent e) {
        Player player = e.getPlayer();

        if (!pendingSellItems.containsKey(player.getUniqueId())) {
            return;
        }

        e.setCancelled(true);
        String message = e.getMessage();

        if (message.equalsIgnoreCase("annuler")) {
            pendingSellItems.remove(player.getUniqueId());
            player.sendMessage("§c§l✖ §cVente annulée !");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
            return;
        }

        try {
            double price = Double.parseDouble(message.replace(",", "."));

            if (price <= 0) {
                player.sendMessage("§c§l✖ §cLe prix doit être supérieur à 0 !");
                player.sendMessage("§7Réessayez ou tapez §4annuler");
                return;
            }

            if (price > 1000000) {
                player.sendMessage("§c§l✖ §cLe prix ne peut pas dépasser 1,000,000 $ !");
                player.sendMessage("§7Réessayez ou tapez §4annuler");
                return;
            }

            ItemStack item = pendingSellItems.remove(player.getUniqueId());
            ItemStack currentHandItem = player.getInventory().getItemInMainHand();

            if (currentHandItem == null || currentHandItem.getType() == Material.AIR ||
                    !currentHandItem.isSimilar(item)) {
                player.sendMessage("§c§l✖ §cVous n'avez plus l'objet en main !");
                return;
            }

            Bukkit.getScheduler().runTask(this, () -> {
                AuctionItem auctionItem = new AuctionItem(UUID.randomUUID(), player.getUniqueId(),
                        item, price, System.currentTimeMillis());

                activeListings.computeIfAbsent(player.getUniqueId(), k -> new ArrayList<>()).add(auctionItem);
                player.getInventory().setItemInMainHand(null);

                player.sendMessage("§a§l✔ §aVotre objet a été mis en vente pour §e" + df.format(price) + " §7$§a !");
                player.sendMessage("§7Tous les joueurs peuvent maintenant le voir et l'acheter !");
                player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.2f);
                saveData();
            });

        } catch (NumberFormatException ex) {
            player.sendMessage("§c§l✖ §cPrix invalide ! Utilisez un nombre.");
            player.sendMessage("§7Exemple: §e57 §7ou §e1250.50");
            player.sendMessage("§7Réessayez ou tapez §4annuler");
        }
    }

    private void openMySalesMenu(Player player) {
        List<AuctionItem> sales = activeListings.getOrDefault(player.getUniqueId(), new ArrayList<>());

        Inventory inv = Bukkit.createInventory(null, 54, "§b§l✦ §3§lMES VENTES §b§l✦");

        int slot = 0;
        for (AuctionItem item : sales) {
            ItemStack display = item.getItem().clone();
            ItemMeta meta = display.getItemMeta();
            List<String> lore = meta.hasLore() ? meta.getLore() : new ArrayList<>();
            lore.add("");
            lore.add("§8§m                                    ");
            lore.add("§6§l💎 Prix actuel: §e§l" + df.format(item.getPrice()) + " §7$");
            lore.add("§7🕐 En vente depuis: §f" + dateFormat.format(new Date(item.getTimestamp())));
            lore.add("§7📊 Quantité: §fx" + display.getAmount());
            lore.add("");
            lore.add("§e§l✎ CLIC GAUCHE §8▸ §7Modifier le prix");
            lore.add("§c§l✖ CLIC DROIT §8▸ §7Annuler la vente");
            lore.add("§8§m                                    ");
            meta.setLore(lore);
            display.setItemMeta(meta);

            inv.setItem(slot++, display);
        }

        double totalValue = sales.stream().mapToDouble(AuctionItem::getPrice).sum();
        ItemStack stats = createGuiItem(Material.PAPER, "§e§l📊 Vos Statistiques",
                "§7Ventes actives: §f" + sales.size(),
                "§7Valeur totale: §a" + df.format(totalValue) + " §7$");
        inv.setItem(45, stats);

        ItemStack back = createGuiItem(Material.ARROW, "§c§l← Retour",
                "§7Retour au menu principal");
        inv.setItem(49, back);

        player.openInventory(inv);
    }

    private void openEditPriceMenu(Player player, AuctionItem item) {
        pendingSellItems.put(player.getUniqueId(), item.getItem().clone());
        player.setMetadata("editingItemId", new org.bukkit.metadata.FixedMetadataValue(this, item.getId().toString()));

        player.closeInventory();
        player.sendMessage("§8§m                                              ");
        player.sendMessage("§e§l✦ §6§lMODIFICATION DU PRIX §e§l✦");
        player.sendMessage("");
        player.sendMessage("§7Objet: §f" + (item.getItem().getItemMeta().hasDisplayName() ?
                item.getItem().getItemMeta().getDisplayName() : item.getItem().getType().name()));
        player.sendMessage("§7Prix actuel: §e" + df.format(item.getPrice()) + " §7$");
        player.sendMessage("");
        player.sendMessage("§e§l➜ §eEntrez le nouveau prix dans le chat");
        player.sendMessage("§7Exemple: §a57 §7ou §a1250.50");
        player.sendMessage("");
        player.sendMessage("§c§l✖ §cTapez §4annuler §cpour annuler");
        player.sendMessage("§8§m                                              ");
    }

    private void openPurchasesMenu(Player player) {
        List<AuctionItem> purchases = purchaseHistory.getOrDefault(player.getUniqueId(), new ArrayList<>());

        Inventory inv = Bukkit.createInventory(null, 54, "§d§l✦ §5§lMES ACHATS §d§l✦");

        int slot = 0;
        for (AuctionItem item : purchases) {
            ItemStack display = item.getItem().clone();
            ItemMeta meta = display.getItemMeta();
            List<String> lore = meta.hasLore() ? meta.getLore() : new ArrayList<>();
            lore.add("");
            lore.add("§8§m                                    ");
            lore.add("§7💰 Acheté pour: §a" + df.format(item.getPrice()) + " §7$");
            lore.add("§7🕐 Date d'achat: §f" + dateFormat.format(new Date(item.getTimestamp())));
            lore.add("§7📊 Quantité: §fx" + display.getAmount());
            lore.add("");
            lore.add("§a§l✔ CLIC GAUCHE §8▸ §7Récupérer");
            lore.add("§8§m                                    ");
            meta.setLore(lore);
            display.setItemMeta(meta);

            inv.setItem(slot++, display);
        }

        double totalSpent = purchases.stream().mapToDouble(AuctionItem::getPrice).sum();
        ItemStack stats = createGuiItem(Material.EMERALD, "§e§l📊 Vos Statistiques",
                "§7Achats en attente: §f" + purchases.size(),
                "§7Valeur totale: §a" + df.format(totalSpent) + " §7$");
        inv.setItem(45, stats);

        if (!purchases.isEmpty()) {
            ItemStack collectAll = createGuiItem(Material.HOPPER, "§a§l📦 Tout Récupérer",
                    "§7Récupère tous vos achats d'un coup",
                    "",
                    "§e§l➜ Clic gauche §7pour récupérer tout");
            inv.setItem(53, collectAll);
        }

        ItemStack back = createGuiItem(Material.ARROW, "§c§l← Retour",
                "§7Retour au menu principal");
        inv.setItem(49, back);

        player.openInventory(inv);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player player = (Player) e.getWhoClicked();

        String title = e.getView().getTitle();

        if (!title.contains("HÔTEL") && !title.contains("MARCHÉ") &&
                !title.contains("VENTES") && !title.contains("ACHATS") &&
                !title.contains("CONFIRMATION")) {
            return;
        }

        e.setCancelled(true);

        if (e.getCurrentItem() == null || e.getCurrentItem().getType() == Material.AIR) return;

        if (title.contains("HÔTEL DES VENTES")) {
            switch (e.getSlot()) {
                case 11: openBrowseMenu(player); break;
                case 13: openSellMenu(player); break;
                case 15: openMySalesMenu(player); break;
                case 22: openPurchasesMenu(player); break;
            }
        }

        else if (title.contains("MARCHÉ GLOBAL")) {
            if (e.getSlot() == 49) {
                openMainMenu(player);
            } else if (e.getSlot() == 48) {
                openBrowseMenu(player);
                player.sendMessage("§a§l✔ §aMarché actualisé !");
            } else if (e.getSlot() < 45) {
                int currentSlot = 0;
                for (Map.Entry<UUID, List<AuctionItem>> entry : activeListings.entrySet()) {
                    for (AuctionItem auctionItem : entry.getValue()) {
                        if (currentSlot == e.getSlot()) {
                            if (auctionItem.getSeller().equals(player.getUniqueId())) {
                                player.sendMessage("§c§l✖ §cVous ne pouvez pas acheter votre propre objet !");
                            } else if (economy.getBalance(player) >= auctionItem.getPrice()) {
                                openConfirmPurchase(player, auctionItem);
                            } else {
                                player.sendMessage("§c§l✖ §cVous n'avez pas assez d'argent !");
                            }
                            return;
                        }
                        currentSlot++;
                    }
                }
            }
        }

        else if (title.contains("CONFIRMATION")) {
            if (e.getSlot() == 11) {
                PendingPurchase pending = pendingPurchases.get(player.getUniqueId());
                if (pending != null) {
                    AuctionItem item = pending.getItem();

                    economy.withdrawPlayer(player, item.getPrice());
                    economy.depositPlayer(Bukkit.getOfflinePlayer(item.getSeller()), item.getPrice());

                    purchaseHistory.computeIfAbsent(player.getUniqueId(), k -> new ArrayList<>()).add(item);

                    List<AuctionItem> sellerItems = activeListings.get(item.getSeller());
                    if (sellerItems != null) {
                        sellerItems.remove(item);
                    }

                    Player seller = Bukkit.getPlayer(item.getSeller());
                    if (seller != null && seller.isOnline()) {
                        seller.sendMessage("§a§l✔ §a" + player.getName() + " a acheté votre objet pour §e" + df.format(item.getPrice()) + " §7$§a !");
                        seller.playSound(seller.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
                    }

                    player.sendMessage("§a§l✔ §aAchat réussi ! Récupérez votre objet dans 'Mes Achats'.");
                    player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);

                    pendingPurchases.remove(player.getUniqueId());
                    saveData();
                    openBrowseMenu(player);
                }
            } else if (e.getSlot() == 15) {
                pendingPurchases.remove(player.getUniqueId());
                openBrowseMenu(player);
                player.sendMessage("§c§l✖ §cAchat annulé.");
            }
        }

        else if (title.contains("MES VENTES")) {
            if (e.getSlot() == 49) {
                openMainMenu(player);
            } else if (e.getSlot() < 45) {
                List<AuctionItem> sales = activeListings.get(player.getUniqueId());
                if (sales != null && e.getSlot() < sales.size()) {
                    AuctionItem item = sales.get(e.getSlot());

                    if (e.isRightClick()) {
                        player.getInventory().addItem(item.getItem());
                        sales.remove(item);
                        player.sendMessage("§c§l✖ §cVente annulée ! Objet retourné dans votre inventaire.");
                        saveData();
                        openMySalesMenu(player);
                    } else if (e.isLeftClick()) {
                        openEditPriceMenu(player, item);
                    }
                }
            }
        }

        else if (title.contains("MES ACHATS")) {
            if (e.getSlot() == 49) {
                openMainMenu(player);
            } else if (e.getSlot() == 53) {
                List<AuctionItem> purchases = purchaseHistory.get(player.getUniqueId());
                if (purchases != null && !purchases.isEmpty()) {
                    int collected = 0;
                    List<AuctionItem> toRemove = new ArrayList<>();

                    for (AuctionItem item : purchases) {
                        if (player.getInventory().firstEmpty() != -1) {
                            player.getInventory().addItem(item.getItem());
                            toRemove.add(item);
                            collected++;
                        }
                    }

                    purchases.removeAll(toRemove);

                    if (collected > 0) {
                        player.sendMessage("§a§l✔ §a" + collected + " objet(s) récupéré(s) avec succès !");
                        saveData();
                        openPurchasesMenu(player);
                    } else {
                        player.sendMessage("§c§l✖ §cInventaire plein !");
                    }
                }
            } else if (e.getSlot() < 45) {
                List<AuctionItem> purchases = purchaseHistory.get(player.getUniqueId());
                if (purchases != null && e.getSlot() < purchases.size()) {
                    AuctionItem item = purchases.get(e.getSlot());

                    if (player.getInventory().firstEmpty() != -1) {
                        player.getInventory().addItem(item.getItem());
                        purchases.remove(item);
                        player.sendMessage("§a§l✔ §aObjet récupéré avec succès !");
                        saveData();
                        openPurchasesMenu(player);
                    } else {
                        player.sendMessage("§c§l✖ §cInventaire plein !");
                    }
                }
            }
        }
    }

    @EventHandler
    public void onPlayerChatForEdit(AsyncPlayerChatEvent e) {
        Player player = e.getPlayer();

        if (!player.hasMetadata("editingItemId")) {
            return;
        }

        if (!pendingSellItems.containsKey(player.getUniqueId())) {
            return;
        }

        e.setCancelled(true);
        String message = e.getMessage();

        if (message.equalsIgnoreCase("annuler")) {
            pendingSellItems.remove(player.getUniqueId());
            player.removeMetadata("editingItemId", this);
            player.sendMessage("§c§l✖ §cModification annulée !");
            Bukkit.getScheduler().runTask(this, () -> openMySalesMenu(player));
            return;
        }

        try {
            double newPrice = Double.parseDouble(message.replace(",", "."));

            if (newPrice <= 0 || newPrice > 1000000) {
                player.sendMessage("§c§l✖ §cLe prix doit être entre 0 et 1,000,000 $ !");
                return;
            }

            String itemId = player.getMetadata("editingItemId").get(0).asString();
            List<AuctionItem> sales = activeListings.get(player.getUniqueId());

            if (sales != null) {
                for (AuctionItem item : sales) {
                    if (item.getId().toString().equals(itemId)) {
                        double oldPrice = item.getPrice();
                        item.setPrice(newPrice);

                        Bukkit.getScheduler().runTask(this, () -> {
                            player.sendMessage("§a§l✔ §aPrix modifié avec succès !");
                            player.sendMessage("§7Ancien prix: §c" + df.format(oldPrice) + " §7$ §8→ §7Nouveau prix: §a" + df.format(newPrice) + " §7$");
                            saveData();
                            openMySalesMenu(player);
                        });
                        break;
                    }
                }
            }

            pendingSellItems.remove(player.getUniqueId());
            player.removeMetadata("editingItemId", this);

        } catch (NumberFormatException ex) {
            player.sendMessage("§c§l✖ §cPrix invalide !");
        }
    }

    private ItemStack createGuiItem(Material material, String name, String... lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(Arrays.asList(lore));
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        item.setItemMeta(meta);
        return item;
    }

    private int getTotalListings() {
        return activeListings.values().stream().mapToInt(List::size).sum();
    }

    static class PendingPurchase {
        private final AuctionItem item;
        private final int slot;

        public PendingPurchase(AuctionItem item, int slot) {
            this.item = item;
            this.slot = slot;
        }

        public AuctionItem getItem() { return item; }
        public int getSlot() { return slot; }
    }

    static class AuctionItem {
        private final UUID id;
        private final UUID seller;
        private final ItemStack item;
        private double price;
        private final long timestamp;

        public AuctionItem(UUID id, UUID seller, ItemStack item, double price, long timestamp) {
            this.id = id;
            this.seller = seller;
            this.item = item;
            this.price = price;
            this.timestamp = timestamp;
        }

        public UUID getId() { return id; }
        public UUID getSeller() { return seller; }
        public ItemStack getItem() { return item; }
        public double getPrice() { return price; }
        public void setPrice(double price) { this.price = price; }
        public long getTimestamp() { return timestamp; }

        public Map<String, Object> serialize() {
            Map<String, Object> map = new HashMap<>();
            map.put("id", id.toString());
            map.put("seller", seller.toString());
            map.put("item", item.serialize());
            map.put("price", price);
            map.put("timestamp", timestamp);
            return map;
        }

        public static AuctionItem deserialize(Map<String, Object> map) {
            return new AuctionItem(
                    UUID.fromString((String) map.get("id")),
                    UUID.fromString((String) map.get("seller")),
                    ItemStack.deserialize((Map<String, Object>) map.get("item")),
                    ((Number) map.get("price")).doubleValue(),
                    ((Number) map.get("timestamp")).longValue()
            );
        }
    }
}