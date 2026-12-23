package com.ultimatepro.ui.inventory

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.ultimatepro.domain.model.InventoryItem
import com.ultimatepro.domain.model.PricebookItem
import com.ultimatepro.domain.model.RestockRequest
import com.ultimatepro.domain.model.Truck
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import com.ultimatepro.ui.common.AppSwitch
import com.ultimatepro.ui.common.CRMCard
import com.ultimatepro.ui.common.QtyStepperRow
import com.ultimatepro.ui.common.ShineHairline
import com.ultimatepro.ui.common.StatusBadge
import java.util.Locale
import kotlinx.coroutines.delay

// ═══════════════════════════════════════════════════════════
//  MAIN INVENTORY SCREEN
// ═══════════════════════════════════════════════════════════

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryScreen(
    onBack: () -> Unit,
    onTruckStock: (String) -> Unit,
    onRestockRequests: () -> Unit,
    vm: InventoryViewModel = hiltViewModel()
) {
    val settings by vm.settings.collectAsState()
    val settingsLoading by vm.settingsLoading.collectAsState()
    var selectedTab by remember { mutableStateOf(0) }
    // David 2026-12-17: each tab follows its own switch on the person's profile (view / edit for
    // own truck, warehouse, other techs' trucks). The server enforces the same switches (web parity).
    val invAuthVm: com.ultimatepro.ui.auth.AuthViewModel = hiltViewModel()
    val perms by invAuthVm.permissions.collectAsState()
    val role by invAuthVm.role.collectAsState()
    // David 2026-12-18: turning inventory on = "change warehouse"; managing trucks = "change other techs' trucks"
    // (both were price book Full, which a tech with "Can edit price book" also has). Server enforced.
    val manager = com.ultimatepro.domain.model.canDo(perms, "inv_warehouse_edit")
    val fleetManager = com.ultimatepro.domain.model.canDo(perms, "inv_trucks_edit")
    val canWarehouseEdit = com.ultimatepro.domain.model.canDo(perms, "inv_warehouse_edit")
    // (key, label): 0 = warehouse, 1 = trucks, 2 = my truck
    val visibleTabs = listOfNotNull(
        if (com.ultimatepro.domain.model.canDo(perms, "inv_warehouse_view")) 0 to "Warehouse" else null,
        if (com.ultimatepro.domain.model.canDo(perms, "inv_trucks_view")) 1 to "Trucks" else null,
        if (com.ultimatepro.domain.model.canDo(perms, "inv_own_view")) 2 to "My Truck" else null,
    )
    val tabIndex = selectedTab.coerceIn(0, (visibleTabs.size - 1).coerceAtLeast(0))

    LaunchedEffect(Unit) { vm.loadSettings() }
    LaunchedEffect(settings.enabled, visibleTabs.size) {
        if (settings.enabled) {
            if (visibleTabs.any { it.first == 0 }) vm.loadWarehouse()
            if (visibleTabs.any { it.first == 1 }) vm.loadTrucks()
        }
    }

    val pullState = rememberPullToRefreshState()
    val isRefreshing by vm.isRefreshing.collectAsState()
    if (pullState.isRefreshing) { LaunchedEffect(Unit) { vm.refresh() } }
    LaunchedEffect(isRefreshing) { if (!isRefreshing) pullState.endRefresh() }

    Scaffold(
        topBar = {
            Column {
            TopAppBar(
                title = { Text("Inventory") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } },
                actions = {
                    if (settings.enabled) {
                        IconButton(onClick = onRestockRequests) { Icon(Icons.Default.Assignment, "Restock Requests") }
                    }
                }
            )
            ShineHairline()
            }
        },
        // QA#91: the outer FAB here had an empty onClick and sat on top of the Trucks tab's
        // own Add Truck button, so tapping + did nothing. The tab's button is the real one.
    ) { padding ->
        if (settingsLoading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        if (!settings.enabled) {
            InventoryDisabledView(
                modifier = Modifier.padding(padding),
                canEnable = manager,
                onEnable = { vm.enableInventory { if (it) { vm.loadWarehouse(); vm.loadTrucks() } } }
            )
            return@Scaffold
        }

        if (visibleTabs.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Inventory2, null, tint = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.size(48.dp))
                    Text("No inventory access", fontWeight = FontWeight.SemiBold)
                    Text("Ask the company owner to turn on inventory for your profile.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            return@Scaffold
        }

        Box(Modifier.fillMaxSize().padding(padding).nestedScroll(pullState.nestedScrollConnection)) {
            Column(Modifier.fillMaxSize()) {
                TabRow(selectedTabIndex = tabIndex) {
                    visibleTabs.forEachIndexed { i, (_, label) ->
                        Tab(selected = tabIndex == i, onClick = { selectedTab = i }, text = { com.ultimatepro.ui.common.FitText(label) })
                    }
                }
                when (visibleTabs[tabIndex].first) {
                    0 -> WarehouseTab(vm, canEdit = canWarehouseEdit)
                    1 -> TrucksTab(vm, onTruckStock, canManage = fleetManager)
                    2 -> MyTruckTab(vm)
                }
            }
            PullToRefreshContainer(state = pullState, modifier = Modifier.align(Alignment.TopCenter))
        }
    }
}

@Composable
private fun InventoryDisabledView(modifier: Modifier = Modifier, canEnable: Boolean = true, onEnable: () -> Unit) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Card(modifier = Modifier.padding(32.dp)) {
            Column(
                Modifier.padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Default.Inventory2, null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                Text("Inventory Management", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "Track parts across your warehouse and trucks",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (canEnable) AppButton(onClick = onEnable, label = "Enable Inventory", modifier = Modifier.fillMaxWidth())
                else Text("Inventory is not turned on for your company.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════
//  WAREHOUSE TAB
// ═══════════════════════════════════════════════════════════

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WarehouseTab(vm: InventoryViewModel, canEdit: Boolean = true) {
    val items by vm.warehouse.collectAsState()
    val loading by vm.warehouseLoading.collectAsState()
    val materials by vm.pricebookMaterials.collectAsState()
    var search by remember { mutableStateOf("") }
    var showAdd by remember { mutableStateOf(false) }
    var editItem by remember { mutableStateOf<InventoryItem?>(null) }

    LaunchedEffect(showAdd) { if (showAdd) vm.loadPricebookMaterials() }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search items…") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            if (canEdit) {
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { showAdd = true }) { Icon(Icons.Default.Add, "Add Item") }
            }
        }

        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            val filtered = items.filter { search.isBlank() || it.itemName.contains(search, ignoreCase = true) || it.sku?.contains(search, ignoreCase = true) == true }
            if (filtered.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Inventory2, null, tint = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.size(48.dp))
                        Text("No warehouse items", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (search.isBlank() && canEdit) AppButton(onClick = { showAdd = true }, label = "Add first item")
                    }
                }
            } else {
                LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filtered, key = { it.id }) { item ->
                        WarehouseItemCard(
                            item = item,
                            canEdit = canEdit,
                            onEdit = { editItem = item },
                            onSaveQty = { newQty, onSuccess, onError ->
                                vm.updateWarehouseQty(item.id, newQty, onSuccess, onError)
                            }
                        )
                    }
                    item { Spacer(Modifier.height(80.dp)) }
                }
            }
        }
    }

    if (showAdd) {
        AddWarehouseItemDialog(
            pricebookItems = materials,
            onDismiss = { showAdd = false },
            onSave = { pbId, qty, min ->
                vm.upsertWarehouseItem(pbId, qty, min) { showAdd = false }
            }
        )
    }
    editItem?.let { item ->
        EditQtyDialog(
            title = "Edit ${item.itemName}",
            item = item,
            onDismiss = { editItem = null },
            onSave = { min ->
                vm.updateWarehouseItem(item.id, minQty = min) { editItem = null }
            }
        )
    }
}

@Composable
private fun WarehouseItemCard(
    item: InventoryItem,
    canEdit: Boolean = true,
    onEdit: () -> Unit,
    onSaveQty: (newQty: Int, onSuccess: () -> Unit, onError: () -> Unit) -> Unit
) {
    val isLow = item.isLowStock
    var localQty by remember(item.id, item.qtyOnHand) { mutableIntStateOf(item.qtyOnHand) }
    var isDirty by remember(item.id) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }

    CRMCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.itemName, fontWeight = FontWeight.SemiBold)
                item.sku?.let { Text("SKU: $it", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text("Min: ${item.minQty}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!canEdit) {
                // No "change warehouse" switch: quantity is read-only.
                Text("Qty ${item.qtyOnHand}", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp))
            } else QtyStepperRow(
                qty = localQty,
                onDecrement = {
                    localQty = (localQty - 1).coerceAtLeast(0)
                    isDirty = localQty != item.qtyOnHand
                },
                onIncrement = { localQty++; isDirty = true },
                minQty = 0,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            if (canEdit && isDirty) {
                IconButton(
                    onClick = {
                        saving = true
                        onSaveQty(
                            localQty,
                            { saving = false; isDirty = false },
                            { saving = false; localQty = item.qtyOnHand; isDirty = false
                              saveError = "Failed to update quantity. Try again." }
                        )
                    },
                    enabled = !saving,
                    modifier = Modifier.size(36.dp)
                ) {
                    if (saving) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.Check, "Save", Modifier.size(18.dp), tint = AppColors.Green)
                }
            }
            if (canEdit) IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, null) }
        }
    }
    saveError?.let { msg ->
        AlertDialog(
            onDismissRequest = { saveError = null },
            title = { Text("Error") },
            text = { Text(msg) },
            confirmButton = { AppButton(onClick = { saveError = null }, label = "OK") }
        )
    }
}

// ═══════════════════════════════════════════════════════════
//  TRUCKS TAB
// ═══════════════════════════════════════════════════════════

@Composable
private fun TrucksTab(vm: InventoryViewModel, onTruckStock: (String) -> Unit, canManage: Boolean = true) {
    val trucks by vm.trucks.collectAsState()
    val loading by vm.trucksLoading.collectAsState()
    var showAdd by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Truck?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current

    Box(Modifier.fillMaxSize()) {
        if (loading && trucks.isEmpty()) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
        } else if (trucks.isEmpty()) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.LocalShipping, null, tint = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.size(48.dp))
                Text("No trucks configured", color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (canManage) AppButton(onClick = { showAdd = true }, label = "Add first truck")
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(trucks, key = { it.id }) { truck ->
                    TruckCard(truck, canManage = canManage, onViewStock = { onTruckStock(truck.id) }, onEdit = { editing = truck }, onDelete = { vm.deleteTruck(truck.id) })
                }
                item { Spacer(Modifier.height(80.dp)) }
            }
        }
        // Add / edit / remove trucks: Price Book full only (server enforces the same).
        if (canManage) FloatingActionButton(
            onClick = { showAdd = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
        ) { Icon(Icons.Default.Add, "Add Truck") }
    }

    if (showAdd) {
        LaunchedEffect(Unit) { vm.loadMembers() }
        val members by vm.members.collectAsState()
        AddTruckDialog(
            members = members,
            onDismiss = { showAdd = false },
            onSave = { name, assignedId, assignedType, assignedName ->
                vm.createTruck(name, assignedId, assignedType, assignedName) { showAdd = false }
            }
        )
    }
    // David 2026-12-07: reassign or unassign an existing truck. Gson drops null map values,
    // so "No one" is sent as "" (the server treats an empty assigned_to_id as unassign).
    editing?.let { t ->
        LaunchedEffect(Unit) { vm.loadMembers() }
        val members by vm.members.collectAsState()
        AddTruckDialog(
            members = members,
            truck = t,
            onDismiss = { editing = null },
            onSave = { name, assignedId, _, assignedName ->
                vm.updateTruck(t.id, mapOf("name" to name, "assigned_to_id" to (assignedId ?: ""),
                    "assigned_to_type" to (if (assignedId != null) "tech" else ""), "assigned_to_name" to (assignedName ?: ""))) { ok ->
                    if (ok) editing = null
                    else android.widget.Toast.makeText(context, "Failed to save truck", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

// Same as web My Truck: the truck assigned to the signed-in user (GET tech-truck), its stock,
// and Request Restock (David 2026-12-07: Android gets restock requests like web).
@Composable
private fun MyTruckTab(vm: InventoryViewModel) {
    val truck by vm.techTruck.collectAsState()
    val loaded by vm.techTruckLoaded.collectAsState()
    val stock by vm.truckStock.collectAsState()
    var showRestock by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(Unit) { vm.loadTechTruckForCurrentUser() }
    LaunchedEffect(truck?.id) { truck?.let { vm.loadTruckStock(it.id) } }

    val t = truck
    if (!loaded) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return }
    if (t == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.LocalShipping, null, tint = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.size(48.dp))
                Text("No truck assigned", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("A truck assigned to you will appear here.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(t.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                AppButton(onClick = { showRestock = true }, label = "Request Restock")
            }
        }
        if (stock.isEmpty()) item {
            Text("No stock on your truck", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp))
        }
        items(stock, key = { it.id }) { item ->
            CRMCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.itemName, fontWeight = FontWeight.Medium)
                        Text("Min: ${item.minQty}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${item.qtyOnHand}", fontWeight = FontWeight.Bold)
                        Text("on hand", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (item.isLowStock) Text("Low Stock", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    if (showRestock) {
        RequestRestockDialog(
            truck = t, truckStock = stock,
            onDismiss = { showRestock = false },
            onSubmit = { truckId, notes, items ->
                vm.createRestockRequest(truckId, notes, items) { err ->
                    if (err == null) showRestock = false
                    android.widget.Toast.makeText(context, err ?: "Restock request sent", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

@Composable
private fun TruckCard(truck: Truck, canManage: Boolean = true, onViewStock: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    var confirmDelete by remember { mutableStateOf(false) }
    CRMCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.LocalShipping, null, tint = AppColors.Blue, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(truck.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                truck.assignedToName?.let {
                    Text("Assigned: $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${truck.itemCount} items", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (truck.lowStockCount > 0) {
                        Text("${truck.lowStockCount} low", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        // Actions on their own row so the name and assignee keep the full width (2026-12-07).
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            AppButton(onClick = onViewStock, label = "View Stock")
            if (canManage) {
                IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, "Edit truck") }
                IconButton(onClick = { confirmDelete = true }) {
                    Icon(Icons.Default.Delete, "Remove truck", tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Remove Truck") },
            text = { Text("Remove \"${truck.name}\"? Stock records will be kept.") },
            confirmButton = { AppButton(onClick = { confirmDelete = false; onDelete() }, label = "Remove", labelColor = MaterialTheme.colorScheme.error) },
            dismissButton = { AppButton(onClick = { confirmDelete = false }, label = "Cancel") }
        )
    }
}

// ═══════════════════════════════════════════════════════════
//  TRUCK STOCK SCREEN
// ═══════════════════════════════════════════════════════════

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TruckStockScreen(
    truckId: String,
    onBack: () -> Unit,
    onRestockRequests: () -> Unit,
    vm: InventoryViewModel = hiltViewModel()
) {
    val trucks by vm.trucks.collectAsState()
    val stock by vm.truckStock.collectAsState()
    val loading by vm.truckStockLoading.collectAsState()
    val warehouse by vm.warehouse.collectAsState()

    val techTruck by vm.techTruck.collectAsState()
    val truck = trucks.find { it.id == truckId } ?: techTruck?.takeIf { it.id == truckId }
    val lowCount = stock.count { it.isLowStock }
    // Moving stock on or off a truck goes through the warehouse, so it needs the warehouse edit
    // switch plus edit on this truck (own truck or other techs' trucks). Same check on the server.
    val stockAuthVm: com.ultimatepro.ui.auth.AuthViewModel = hiltViewModel()
    val stockPerms by stockAuthVm.permissions.collectAsState()
    val myId by produceState<String?>(null) { value = vm.currentUserId() }
    val ownTruck = truck?.assignedToType == "tech" && truck?.assignedToId != null && truck?.assignedToId == myId
    val canMove = com.ultimatepro.domain.model.canDo(stockPerms, "inv_warehouse_edit") &&
        com.ultimatepro.domain.model.canDo(stockPerms, if (ownTruck) "inv_own_edit" else "inv_trucks_edit")

    var showSendItems by remember { mutableStateOf(false) }
    var showRestock by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(truckId) { vm.loadWarehouse(); vm.loadTruckStock(truckId); if (trucks.isEmpty()) vm.loadTrucks() }

    Scaffold(
        topBar = {
            Column {
            TopAppBar(
                title = { Text(truck?.name ?: "Truck Stock") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } },
                actions = {
                    if (canMove) IconButton(onClick = { showSendItems = true }) { Icon(Icons.Default.Add, "Add Item") }
                    IconButton(onClick = onRestockRequests) { Icon(Icons.Default.Assignment, "Restock Requests") }
                }
            )
            ShineHairline()
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // Low stock banner
            if (lowCount > 0) {
                Surface(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.medium
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.error)
                        Text("$lowCount item${if (lowCount != 1) "s" else ""} low, consider restocking", color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }

            if (loading && stock.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else if (stock.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.Inventory2, null, tint = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.size(48.dp))
                        Text("No items on this truck", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (canMove) AppButton(onClick = { showSendItems = true }, label = "Send items to truck")
                    }
                }
            } else {
                LazyColumn(
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(stock, key = { it.id }) { item ->
                        TruckStockItemCard(
                            item = item,
                            canMove = canMove,
                            warehouseQtyForItem = warehouse.find { it.pricebookItemId == item.pricebookItemId }?.qtyOnHand ?: 0,
                            onSaveQty = { newQty, prevQty, onSuccess, onError ->
                                vm.updateTruckQty(truckId, item.pricebookItemId, newQty, prevQty, item.minQty, item.isPermanent) {
                                    if (it) onSuccess() else onError()
                                }
                            },
                            onRemove = { _, onSuccess, onError ->
                                vm.deleteTruckStockWithReturn(truckId, item.id) {
                                    if (it) onSuccess() else onError()
                                }
                            }
                        )
                    }
                    item { Spacer(Modifier.height(80.dp)) }
                }
            }

            // Bottom action buttons (Request Restock added 2026-12-07, same as web Truck Stock)
            AppButton(
                onClick = { showRestock = true },
                label = "Request Restock",
                enabled = truck != null,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp)
            )
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (canMove) AppButton(
                    onClick = { showSendItems = true },
                    label = "Send Items",
                    modifier = Modifier.weight(1f),
                    leadingIcon = Icons.Default.MoveToInbox
                )
                AppButton(
                    onClick = onRestockRequests,
                    label = "Requests",
                    modifier = Modifier.weight(1f),
                    leadingIcon = Icons.Default.Assignment
                )
            }
        }
    }

    if (showSendItems) {
        AddTruckStockDialog(
            warehouseItems = warehouse,
            onDismiss = { showSendItems = false },
            onSave = { pbId, qty, min, perm ->
                vm.sendItemsToTruck(
                    truckId,
                    listOf(mapOf("pricebook_item_id" to pbId, "qty" to qty, "min_qty" to min, "is_permanent" to perm))
                ) { showSendItems = false }
            }
        )
    }
    if (showRestock && truck != null) {
        RequestRestockDialog(
            truck = truck, truckStock = stock,
            onDismiss = { showRestock = false },
            onSubmit = { tid, notes, items ->
                vm.createRestockRequest(tid, notes, items) { err ->
                    if (err == null) showRestock = false
                    android.widget.Toast.makeText(context, err ?: "Restock request sent", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

@Composable
private fun TruckStockItemCard(
    item: InventoryItem,
    canMove: Boolean = true,
    warehouseQtyForItem: Int,
    onSaveQty: (newQty: Int, prevQty: Int, onSuccess: () -> Unit, onError: () -> Unit) -> Unit,
    onRemove: (qty: Int, onSuccess: () -> Unit, onError: () -> Unit) -> Unit
) {
    // max = current truck qty + available warehouse qty (can take from warehouse)
    val maxQty = item.qtyOnHand + warehouseQtyForItem
    var localQty by remember(item.id, item.qtyOnHand) { mutableIntStateOf(item.qtyOnHand) }
    var saving by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }

    // Debounced auto-save: fires 800ms after last change
    LaunchedEffect(localQty) {
        if (localQty == item.qtyOnHand) return@LaunchedEffect
        delay(800)
        val prevQty = item.qtyOnHand
        saving = true
        onSaveQty(
            localQty, prevQty,
            { saving = false },
            { saving = false; localQty = item.qtyOnHand
              saveError = "Failed to update quantity. Try again." }
        )
    }

    CRMCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.itemName, fontWeight = FontWeight.SemiBold)
                    if (item.isPermanent) StatusBadge("Permanent", AppColors.Blue, small = true)
                }
                item.sku?.let { Text("SKU: $it", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text("Min: ${item.minQty}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (saving) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(4.dp))
            }
            if (canMove) {
                QtyStepperRow(
                    qty = localQty,
                    onDecrement = { if (localQty > 0) localQty-- },
                    onIncrement = { if (localQty < maxQty) localQty++ },
                    minQty = 0,
                    maxQty = maxQty
                )
                AppButton(onClick = { confirmRemove = true }, label = "Remove", labelColor = MaterialTheme.colorScheme.error)
            } else {
                Text("Qty ${item.qtyOnHand}", fontWeight = FontWeight.SemiBold)
            }
        }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove Item") },
            text = { Text("Remove \"${item.itemName}\" from truck? $localQty unit${if (localQty != 1) "s" else ""} will be returned to warehouse.") },
            confirmButton = {
                AppButton(onClick = {
                    confirmRemove = false
                    onRemove(localQty, {}, { saveError = "Failed to remove item. Try again." })
                }, label = "Remove", labelColor = MaterialTheme.colorScheme.error)
            },
            dismissButton = { AppButton(onClick = { confirmRemove = false }, label = "Cancel") }
        )
    }
    saveError?.let { msg ->
        AlertDialog(
            onDismissRequest = { saveError = null },
            title = { Text("Error") },
            text = { Text(msg) },
            confirmButton = { AppButton(onClick = { saveError = null }, label = "OK") }
        )
    }
}

// ═══════════════════════════════════════════════════════════
//  RESTOCK REQUESTS SCREEN
// ═══════════════════════════════════════════════════════════

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestockRequestsScreen(
    onBack: () -> Unit,
    onDetail: (String) -> Unit,
    vm: InventoryViewModel = hiltViewModel()
) {
    val requests by vm.restockRequests.collectAsState()
    val loading by vm.restockLoading.collectAsState()
    var filterStatus by remember { mutableStateOf("all") }

    LaunchedEffect(filterStatus) { vm.loadRestockRequests(filterStatus.takeIf { it != "all" }) }

    Scaffold(
        topBar = {
            Column {
            TopAppBar(
                title = { Text("Restock Requests") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } }
            )
            ShineHairline()
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // Filter chips
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("all", "pending", "fulfilled").forEach { s ->
                    FilterChip(selected = filterStatus == s, onClick = { filterStatus = s }, label = { Text(s.replaceFirstChar { it.uppercase() }) })
                }
            }
            if (loading && requests.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else if (requests.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No restock requests", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(requests, key = { it.id }) { request ->
                        RestockRequestCard(request, onClick = { onDetail(request.id) })
                    }
                    item { Spacer(Modifier.height(80.dp)) }
                }
            }
        }
    }
}

@Composable
private fun RestockRequestCard(request: RestockRequest, onClick: () -> Unit) {
    val statusColor = if (request.status == "pending") AppColors.Orange else AppColors.Green
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(request.truckName ?: "Unknown truck", fontWeight = FontWeight.SemiBold)
                request.requestedByName?.let { Text("By: $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                request.createdAt?.let { com.ultimatepro.util.formatLocalInstant(it) }?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text("${request.items.size} item${if (request.items.size != 1) "s" else ""}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StatusBadge(request.status.replaceFirstChar { it.uppercase() }, statusColor, small = true)
        }
    }
}

// ═══════════════════════════════════════════════════════════
//  RESTOCK REQUEST DETAIL SCREEN
// ═══════════════════════════════════════════════════════════

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestockRequestDetailScreen(
    requestId: String,
    onBack: () -> Unit,
    vm: InventoryViewModel = hiltViewModel()
) {
    val requests by vm.restockRequests.collectAsState()
    val request = requests.find { it.id == requestId }
    // David 2026-12-18: fulfilling takes warehouse stock = "change warehouse" (server enforced).
    val rrAuthVm: com.ultimatepro.ui.auth.AuthViewModel = hiltViewModel()
    val rrPerms by rrAuthVm.permissions.collectAsState()
    val canFulfill = com.ultimatepro.domain.model.canDo(rrPerms, "inv_warehouse_edit")

    // Fulfilled quantity state per item (QtyStepperRow, default = qty requested, same as web)
    val fulfilledQtys = remember { mutableStateMapOf<String, Int>() }
    var fulfillError by remember { mutableStateOf<String?>(null) }
    var fulfilling by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { if (requests.isEmpty()) vm.loadRestockRequests() }
    LaunchedEffect(request) {
        request?.items?.forEach { item ->
            if (fulfilledQtys[item.pricebookItemId] == null) fulfilledQtys[item.pricebookItemId] = item.qtyRequested
        }
    }

    Scaffold(
        topBar = {
            Column {
            TopAppBar(
                title = { Text("Restock Request") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } }
            )
            ShineHairline()
            }
        }
    ) { padding ->
        if (request == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }

        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            CRMCard {
                val statusColor = if (request.status == "pending") AppColors.Orange else AppColors.Green
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Request Details", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    StatusBadge(request.status.replaceFirstChar { it.uppercase() }, statusColor)
                }
                Spacer(Modifier.height(8.dp))
                request.truckName?.let { Text("Truck: $it", fontWeight = FontWeight.Medium) }
                request.requestedByName?.let { Text("Requested by: $it", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                request.createdAt?.let { com.ultimatepro.util.formatLocalInstant(it) }?.let { Text("Date: $it", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                request.notes?.let { Text("Notes: $it", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (request.status == "fulfilled") {
                    request.fulfilledAt?.let { com.ultimatepro.util.formatLocalInstant(it) }?.let { Text("Fulfilled: $it", fontSize = 13.sp, color = AppColors.Green) }
                }
            }

            CRMCard {
                Text("Items", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                request.items.forEach { item ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(item.itemName, fontWeight = FontWeight.Medium)
                            Text("Requested: ${item.qtyRequested}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (request.status == "pending") {
                            val q = fulfilledQtys[item.pricebookItemId] ?: 0
                            QtyStepperRow(
                                qty = q,
                                onDecrement = { fulfilledQtys[item.pricebookItemId] = (q - 1).coerceAtLeast(0) },
                                onIncrement = { fulfilledQtys[item.pricebookItemId] = q + 1 },
                                minQty = 0
                            )
                        } else {
                            Text("Fulfilled: ${item.qtyFulfilled}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppColors.Green)
                        }
                    }
                    HorizontalDivider()
                }
            }

            if (request.status == "pending" && canFulfill) {
                fulfillError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                }
                AppButton(
                    onClick = {
                        val items = request.items.map { item ->
                            mapOf(
                                "pricebook_item_id" to item.pricebookItemId,
                                "qty_fulfilled" to (fulfilledQtys[item.pricebookItemId] ?: 0)
                            )
                        }
                        fulfilling = true; fulfillError = null
                        vm.fulfillRestockRequest(requestId, items) { err ->
                            fulfilling = false
                            if (err == null) onBack() else fulfillError = err
                        }
                    },
                    label = "Fulfill Request",
                    loading = fulfilling,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

// ═══════════════════════════════════════════════════════════
//  SHARED DIALOGS
// ═══════════════════════════════════════════════════════════

@Composable
private fun EditQtyDialog(
    title: String,
    item: InventoryItem,
    onDismiss: () -> Unit,
    onSave: (minQty: Int) -> Unit
) {
    var minText by remember { mutableStateOf(item.minQty.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(item.itemName, fontWeight = FontWeight.SemiBold)
                item.sku?.let { Text("SKU: $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                OutlinedTextField(
                    value = minText,
                    onValueChange = { minText = it },
                    label = { Text("Min Qty (low stock threshold)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            AppButton(onClick = { onSave(minText.toIntOrNull() ?: 0) }, label = "Save")
        },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditStockItemDialog(
    item: InventoryItem,
    onDismiss: () -> Unit,
    onSave: (qtyOnHand: Int, minQty: Int, isPermanent: Boolean) -> Unit
) {
    var qtyText by remember { mutableStateOf(item.qtyOnHand.toString()) }
    var minText by remember { mutableStateOf(item.minQty.toString()) }
    var isPermanent by remember { mutableStateOf(item.isPermanent) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.itemName) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = qtyText,
                    onValueChange = { qtyText = it },
                    label = { Text("Qty on Hand") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = minText,
                    onValueChange = { minText = it },
                    label = { Text("Min Qty") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Permanent item on this truck", Modifier.weight(1f))
                    AppSwitch(checked = isPermanent, onCheckedChange = { isPermanent = it })
                }
            }
        },
        confirmButton = {
            AppButton(onClick = { onSave(qtyText.toIntOrNull() ?: item.qtyOnHand, minText.toIntOrNull() ?: item.minQty, isPermanent) }, label = "Save")
        },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTruckDialog(
    members: List<com.ultimatepro.domain.model.User>,
    truck: Truck? = null,   // set = Edit Truck (rename / reassign / unassign)
    onDismiss: () -> Unit,
    onSave: (name: String, assignedToId: String?, assignedToType: String?, assignedToName: String?) -> Unit
) {
    var name by remember { mutableStateOf(truck?.name ?: "") }
    // QA#89: pick a team member so the truck is linked by user id (My Truck and Restock
    // find the truck by assigned_to_id). A typed name was never linked to anyone.
    var picked by remember { mutableStateOf<com.ultimatepro.domain.model.User?>(null) }
    var open by remember { mutableStateOf(false) }
    val label: (com.ultimatepro.domain.model.User) -> String = { "${it.first_name} ${it.last_name}".trim() }
    // Edit: preselect the current assignee once members load. If they are no longer an active
    // member, keep them as-is (keepCurrent) so Save does not unassign by accident.
    var keepCurrent by remember { mutableStateOf(truck?.assignedToId != null) }
    LaunchedEffect(members) {
        val id = truck?.assignedToId
        if (id != null && picked == null && keepCurrent) members.find { it.id == id }?.let { picked = it; keepCurrent = false }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (truck != null) "Edit Truck" else "Add Truck") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Truck Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
                    OutlinedTextField(
                        value = picked?.let(label) ?: if (keepCurrent) (truck?.assignedToName ?: "Current assignee") else "No one",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Assigned to") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
                        modifier = Modifier.fillMaxWidth().menuAnchor()
                    )
                    ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        DropdownMenuItem(text = { Text("No one") }, onClick = { picked = null; keepCurrent = false; open = false })
                        members.forEach { m ->
                            DropdownMenuItem(text = { Text(label(m)) }, onClick = { picked = m; keepCurrent = false; open = false })
                        }
                    }
                }
            }
        },
        confirmButton = {
            AppButton(onClick = {
                if (keepCurrent && truck != null) onSave(name.trim(), truck.assignedToId, "tech", truck.assignedToName)
                else onSave(name.trim(), picked?.id, picked?.let { "tech" }, picked?.let(label))
            }, label = "Save", enabled = name.isNotBlank())
        },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") }
    )
}

@Composable
private fun AddWarehouseItemDialog(
    pricebookItems: List<PricebookItem>,
    onDismiss: () -> Unit,
    onSave: (pricebookItemId: String, qtyOnHand: Int, minQty: Int) -> Unit
) {
    var search by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<PricebookItem?>(null) }
    var qty by remember(selected?.id) { mutableIntStateOf(0) }
    var minText by remember { mutableStateOf("0") }

    val filtered = remember(search, pricebookItems) {
        if (search.isBlank()) pricebookItems
        else pricebookItems.filter {
            it.name.contains(search, ignoreCase = true) ||
            it.sku?.contains(search, ignoreCase = true) == true
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (selected == null) "Add to Warehouse" else selected!!.name) },
        text = {
            if (selected == null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text("Search by name or SKU…") },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Box(Modifier.heightIn(max = 260.dp)) {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (filtered.isEmpty()) {
                                item {
                                    Text(
                                        if (pricebookItems.isEmpty()) "No materials in pricebook yet" else "No matches",
                                        modifier = Modifier.padding(vertical = 12.dp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                items(filtered, key = { it.id }) { item ->
                                    ListItem(
                                        headlineContent = { Text(item.name, fontWeight = FontWeight.Medium) },
                                        supportingContent = item.sku?.let { sku -> { Text("SKU: $sku", fontSize = 12.sp) } },
                                        modifier = Modifier.clickable { selected = item }
                                    )
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    selected!!.sku?.let {
                        Text("SKU: $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Qty on Hand", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        QtyStepperRow(
                            qty = qty,
                            onDecrement = { qty = (qty - 1).coerceAtLeast(0) },
                            onIncrement = { qty++ },
                            minQty = 0
                        )
                    }
                    OutlinedTextField(
                        value = minText,
                        onValueChange = { minText = it },
                        label = { Text("Min Qty") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            if (selected != null) {
                AppButton(onClick = {
                    onSave(selected!!.id, qty, minText.toIntOrNull() ?: 0)
                }, label = "Add to Warehouse")
            }
        },
        dismissButton = {
            AppButton(onClick = { if (selected != null) selected = null else onDismiss() }, label = if (selected != null) "Back" else "Cancel")
        }
    )
}

@Composable
private fun AddTruckStockDialog(
    warehouseItems: List<InventoryItem>,
    onDismiss: () -> Unit,
    onSave: (pricebookItemId: String, qtyOnHand: Int, minQty: Int, isPermanent: Boolean) -> Unit
) {
    var search by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<InventoryItem?>(null) }
    var qty by remember(selected?.id) { mutableIntStateOf(1) }
    var minText by remember { mutableStateOf("0") }
    var isPermanent by remember { mutableStateOf(false) }

    val filtered = remember(search, warehouseItems) {
        if (search.isBlank()) warehouseItems
        else warehouseItems.filter {
            it.itemName.contains(search, ignoreCase = true) ||
            it.sku?.contains(search, ignoreCase = true) == true
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (selected == null) "Add to Truck" else selected!!.itemName) },
        text = {
            if (selected == null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text("Search warehouse items…") },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Box(Modifier.heightIn(max = 260.dp)) {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (filtered.isEmpty()) {
                                item {
                                    Text(
                                        if (warehouseItems.isEmpty()) "No items in warehouse yet" else "No matches",
                                        modifier = Modifier.padding(vertical = 12.dp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                items(filtered, key = { it.id }) { item ->
                                    ListItem(
                                        headlineContent = { Text(item.itemName, fontWeight = FontWeight.Medium) },
                                        supportingContent = item.sku?.let { sku -> { Text("SKU: $sku", fontSize = 12.sp) } },
                                        modifier = Modifier.clickable { selected = item }
                                    )
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    selected!!.sku?.let {
                        Text("SKU: $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        "Available in warehouse: ${selected!!.qtyOnHand}",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Qty to Send", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        QtyStepperRow(
                            qty = qty,
                            onDecrement = { qty = (qty - 1).coerceAtLeast(1) },
                            onIncrement = { qty++ },
                            minQty = 1,
                            maxQty = selected!!.qtyOnHand.coerceAtLeast(1)
                        )
                    }
                    OutlinedTextField(
                        value = minText,
                        onValueChange = { minText = it },
                        label = { Text("Min Qty") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Permanent item on this truck", Modifier.weight(1f))
                        AppSwitch(checked = isPermanent, onCheckedChange = { isPermanent = it })
                    }
                }
            }
        },
        confirmButton = {
            if (selected != null) {
                AppButton(onClick = {
                    onSave(selected!!.pricebookItemId, qty, minText.toIntOrNull() ?: 0, isPermanent)
                }, label = "Add to Truck")
            }
        },
        dismissButton = {
            AppButton(onClick = { if (selected != null) selected = null else onDismiss() }, label = if (selected != null) "Back" else "Cancel")
        }
    )
}

// ═══════════════════════════════════════════════════════════
//  REQUEST RESTOCK DIALOG (used from pricebook)
// ═══════════════════════════════════════════════════════════

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RequestRestockDialog(
    truck: Truck,
    truckStock: List<InventoryItem>,
    onDismiss: () -> Unit,
    onSubmit: (truckId: String, notes: String?, items: List<Map<String, Any?>>) -> Unit
) {
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    val qtys     = remember { mutableStateMapOf<String, Int>() }
    var notes by remember { mutableStateOf("") }

    // Pre-select all permanent items
    LaunchedEffect(truckStock) {
        truckStock.filter { it.isPermanent }.forEach { item ->
            selected[item.pricebookItemId] = true
            qtys[item.pricebookItemId]     = 1
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Request Restock: ${truck.name}") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (truckStock.isEmpty()) {
                    Text("No items configured on this truck.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    truckStock.forEach { item ->
                        val isSelected = selected[item.pricebookItemId] == true
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { selected[item.pricebookItemId] = it }
                            )
                            Column(Modifier.weight(1f)) {
                                Text(item.itemName, fontSize = 13.sp)
                                Text("On hand: ${item.qtyOnHand}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (isSelected) {
                                QtyStepperRow(
                                    qty = qtys[item.pricebookItemId] ?: 1,
                                    onDecrement = { qtys[item.pricebookItemId] = ((qtys[item.pricebookItemId] ?: 1) - 1).coerceAtLeast(1) },
                                    onIncrement = { qtys[item.pricebookItemId] = (qtys[item.pricebookItemId] ?: 1) + 1 },
                                    minQty = 1
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = notes, onValueChange = { notes = it },
                    label = { Text("Notes (optional)") },
                    maxLines = 2, modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            AppButton(onClick = {
                val items = truckStock.filter { selected[it.pricebookItemId] == true }.map { item ->
                    mapOf("pricebook_item_id" to item.pricebookItemId, "item_name" to item.itemName, "qty_requested" to (qtys[item.pricebookItemId] ?: 1))
                }
                if (items.isNotEmpty()) onSubmit(truck.id, notes.ifBlank { null }, items)
            }, label = "Send Request", enabled = truckStock.any { selected[it.pricebookItemId] == true })
        },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") }
    )
}
