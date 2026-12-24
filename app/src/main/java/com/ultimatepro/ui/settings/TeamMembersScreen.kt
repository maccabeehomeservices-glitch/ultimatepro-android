@file:OptIn(ExperimentalMaterial3Api::class)

package com.ultimatepro.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.domain.model.User
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import com.ultimatepro.ui.common.ShineHairline
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

// ─── State ────────────────────────────────────────────────────────────────────
// Permissions build (David, 2026-12-13): Add opens a role list; a role opens its setup screen
// with the package pre-filled (summary per section, tap to adjust), pay, map color, a login
// invite and "Save as new role". Changing a switch on a person marks him Custom. Same as web
// (web/src/pages/settings/UserManagement.jsx).

data class TeamMembersState(
    val loading:    Boolean       = true,
    val saving:     Boolean       = false,
    val users:      List<User>    = emptyList(),
    val permSchema: PermSchema?   = null,
    val snack:      String?       = null,
    val snackError: Boolean       = false,
    val formError:  String?       = null,   // the server's answer, shown inside the open form
    val formNote:   String?       = null,
    val meId:       String?       = null,   // QA#126: the signed-in user's own row
    val canInvite:  Boolean       = false,  // invite_team switch
    val canPay:     Boolean       = false,  // accounting full + adjust_pay: pay setup on the profile
    val techReminderMinutes: Int? = null,   // company-wide reminder time; null = not loaded (no access or no route yet)
)

data class TeamMemberForm(
    val firstName: String = "",
    val lastName:  String = "",
    val email:     String = "",
    val phone:     String = "",
    val role:      String = "technician",
    val password:  String = "",
    val sendInvite: Boolean = true,
    val color:     String = "#1565C0",
    val commissionPct: String = "",
    val hourlyRate: String = "",
    val customRoleId: String? = null,
    val roleName:  String = "",             // "New role" mode
    // Full package (flat: section -> level, "toggle:<key>" -> "true"/"false").
    val permissions: Map<String, String> = emptyMap(),
)

// ─── ViewModel ────────────────────────────────────────────────────────────────

@HiltViewModel
class TeamMembersViewModel @Inject constructor(
    private val repo: CrmRepository
) : ViewModel() {

    private val _s = MutableStateFlow(TeamMembersState())
    val state = _s.asStateFlow()

    init { load(); loadPermSchema() }

    fun load() {
        viewModelScope.launch {
            _s.update { it.copy(loading = true) }
            val me = repo.getCurrentUser()?.id
            val perms = repo.getMyPermissions().ifEmpty { repo.getStoredPermissions() }
            val canInvite = com.ultimatepro.domain.model.canDo(perms, "invite_team")
            val canPay = com.ultimatepro.domain.model.canUi(repo.getCurrentUser()?.role, perms, "accounting_earnings", "full") &&
                com.ultimatepro.domain.model.canDo(perms, "adjust_pay")
            _s.update { it.copy(canPay = canPay) }
            (repo.getTechReminderMinutes() as? Result.Success)?.data?.let { m -> _s.update { it.copy(techReminderMinutes = m) } }
            // QA#126: include people who left the team so they show (marked) and can rejoin.
            when (val r = repo.getUsers(includeOffTeam = true)) {
                is Result.Success -> _s.update { it.copy(loading = false, users = r.data, meId = me, canInvite = canInvite) }
                is Result.Error   -> _s.update { it.copy(loading = false, snack = "Failed to load", snackError = true, canInvite = canInvite) }
            }
        }
    }

    fun loadPermSchema() {
        viewModelScope.launch {
            when (val r = repo.getPermissionSchema()) {
                is Result.Success -> _s.update { it.copy(permSchema = parsePermSchema(r.data)) }
                is Result.Error -> { /* schema optional; the package editor simply won't render */ }
            }
        }
    }

    private fun pay(form: TeamMemberForm): Map<String, Any?> = buildMap {
        form.commissionPct.toDoubleOrNull()?.let { put("commission_pct", it) }
        form.hourlyRate.toDoubleOrNull()?.let { put("hourly_rate", it) }
    }

    fun create(form: TeamMemberForm, onDone: () -> Unit) {
        viewModelScope.launch {
            _s.update { it.copy(saving = true) }
            val data = buildMap<String, Any?> {
                put("first_name", form.firstName.trim())
                put("last_name", form.lastName.trim())
                put("email", form.email.trim())
                put("phone", form.phone.trim().ifEmpty { null })
                put("role", form.role)
                put("permissions", diffPackage(_s.value.permSchema, form.role, form.permissions))
                put("custom_role_id", form.customRoleId)
                put("color", form.color)
                putAll(pay(form))
                if (form.sendInvite) put("send_invite", true) else put("password", form.password)
            }
            when (val r = repo.createUser(data)) {
                is Result.Success -> {
                    val failed = form.sendInvite && r.data.invite_sent == false
                    _s.update { it.copy(saving = false, snackError = failed, snack = when {
                        failed -> "Added, but the invite email failed. Use Resend invite."
                        form.sendInvite -> "Added. The invite was sent."
                        else -> "Added. If they already sign in to UltimatePro, they got an invite by email and keep their own password."
                    }) }
                    onDone(); load()
                }
                is Result.Error -> _s.update { it.copy(saving = false, formError = r.message) }
            }
        }
    }

    fun clearForm() = _s.update { it.copy(formError = null, formNote = null) }

    /** A forgotten password: the link goes to the person's own email; nobody here sees or sets it. */
    fun sendResetLink(u: User) {
        viewModelScope.launch {
            clearForm()
            when (val r = repo.sendResetLink(u.id)) {
                is Result.Success -> _s.update { if (r.data["sent"] == true) it.copy(formNote = "Reset link sent to ${u.email}") else it.copy(formError = "The email could not be sent. Please try again.") }
                is Result.Error -> _s.update { it.copy(formError = r.message) }
            }
        }
    }

    /** Locked out after a reset, without their phone: they read the number from their own screen. */
    fun confirmPerson(u: User, number: String, onDone: (String?) -> Unit) = viewModelScope.launch {
        when (val r = repo.confirmTeamPerson(u.id, number)) {
            is Result.Success -> { _s.update { it.copy(formNote = "Confirmed. Your company opens on their device by itself.") }; onDone(null) }
            is Result.Error -> onDone(r.message)
        }
    }

    fun saveRole(name: String, baseRole: String, pkg: Map<String, String>, onSaved: (String) -> Unit = {}) {
        viewModelScope.launch {
            if (name.isBlank()) { _s.update { it.copy(formError = "Give the role a name") }; return@launch }
            val data = mapOf<String, Any?>("name" to name.trim(), "base_role" to baseRole,
                "permissions" to (diffPackage(_s.value.permSchema, baseRole, pkg) ?: emptyMap<String, Any>()))
            when (val r = repo.createCustomRole(data)) {
                is Result.Success -> {
                    _s.update { it.copy(snack = "Role \"${name.trim()}\" saved", snackError = false) }
                    onSaved(r.data["id"]?.toString() ?: ""); loadPermSchema()
                }
                is Result.Error -> _s.update { it.copy(formError = r.message) }
            }
        }
    }

    fun deleteRole(id: String) {
        viewModelScope.launch {
            when (val r = repo.deleteCustomRole(id)) {
                is Result.Success -> { _s.update { it.copy(snack = "Role deleted", snackError = false) }; loadPermSchema() }
                is Result.Error -> _s.update { it.copy(snack = r.message, snackError = true) }
            }
        }
    }

    fun resendInvite(id: String) {
        viewModelScope.launch {
            when (val r = repo.resendInvite(id)) {
                is Result.Success -> _s.update { it.copy(snack = if (r.data["invite_sent"] == true) "Invite sent" else "The invite email failed", snackError = r.data["invite_sent"] != true) }
                is Result.Error -> _s.update { it.copy(snack = r.message, snackError = true) }
            }
        }
    }

    /** QA#126 (David's 78): leave or rejoin the team yourself; login unchanged. */
    fun setOnTeam(onTeam: Boolean) {
        viewModelScope.launch {
            when (val r = repo.setOnTeam(onTeam)) {
                is Result.Success -> { _s.update { it.copy(snack = if (onTeam) "You are back on the team" else "You left the team. Your login still works.", snackError = false) }; load() }
                is Result.Error -> _s.update { it.copy(snack = r.message, snackError = true) }
            }
        }
    }

    fun update(id: String, form: TeamMemberForm, onDone: () -> Unit) {
        viewModelScope.launch {
            _s.update { it.copy(saving = true) }
            val data = buildMap<String, Any?> {
                put("first_name", form.firstName.trim())
                put("last_name",  form.lastName.trim())
                put("phone",      form.phone.trim().ifEmpty { null })
                if (form.role != "owner") {   // QA#126: owner edits own row; role and package stay
                    put("role", form.role)
                    // QA#95: {} resets to the role package
                    put("permissions", diffPackage(_s.value.permSchema, form.role, form.permissions) ?: emptyMap<String, Any>())
                    put("custom_role_id", form.customRoleId)
                }
                put("color", form.color)
                // Edit: pay is saved by the pay setup section (pay route), not here.
                // Email and password belong to the person (My Account).
            }
            when (val r = repo.updateUser(id, data)) {
                is Result.Success -> {
                    _s.update { it.copy(saving = false, snack = "Saved", snackError = false) }
                    onDone(); load()
                }
                is Result.Error -> _s.update { it.copy(saving = false, formError = r.message) }
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            when (val r = repo.deleteUser(id)) {
                is Result.Success -> { _s.update { it.copy(snack = "User removed", snackError = false) }; load() }
                is Result.Error -> _s.update { it.copy(snack = r.message, snackError = true) }
            }
        }
    }

    fun reactivate(id: String) {
        viewModelScope.launch {
            when (val r = repo.reactivateUser(id)) {
                is Result.Success -> { _s.update { it.copy(snack = "User reactivated", snackError = false) }; load() }
                is Result.Error -> _s.update { it.copy(snack = r.message, snackError = true) }
            }
        }
    }

    fun clearSnack() = _s.update { it.copy(snack = null) }
}

fun roleLabelFor(u: User, schema: PermSchema?): String {
    val labels = schema?.roleLabels?.ifEmpty { null } ?: FALLBACK_ROLE_LABELS
    if (u.role == "owner") return labels["owner"] ?: "Owner"
    u.custom_role_name?.takeIf { it.isNotBlank() }?.let { return it }
    val custom = !u.permissions.isNullOrEmpty() || !u.permission_toggles.isNullOrEmpty()
    return (labels[u.role] ?: u.role) + if (custom) " (Custom)" else ""
}

// ─── Screen ───────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeamMembersScreen(
    onBack: () -> Unit,
    onAddRosterTech: () -> Unit = {},
    vm: TeamMembersViewModel = hiltViewModel()
) {
    val s by vm.state.collectAsState()
    var picker     by remember { mutableStateOf(false) }
    var addForm    by remember { mutableStateOf<Pair<String, TeamMemberForm>?>(null) }   // mode to form
    var editTarget by remember { mutableStateOf<User?>(null) }
    var deleteTarget by remember { mutableStateOf<User?>(null) }
    var leaveConfirm by remember { mutableStateOf(false) }   // QA#126
    val labels = s.permSchema?.roleLabels?.ifEmpty { null } ?: FALLBACK_ROLE_LABELS

    LaunchedEffect(s.snack) {
        if (s.snack != null) {
            kotlinx.coroutines.delay(3000)
            vm.clearSnack()
        }
    }

    fun startWith(role: String, custom: CustomRole? = null) {
        picker = false
        vm.clearForm()
        val base = custom?.baseRole ?: if (role == "newrole") "technician" else role
        addForm = (if (role == "newrole") "newrole" else "person") to TeamMemberForm(
            role = base, customRoleId = custom?.id,
            permissions = resolvePackage(s.permSchema, base, custom?.permissions ?: emptyMap()))
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Team Members", fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                        }
                    },
                    actions = {
                        if (s.canInvite) AppButton(onClick = { picker = true }, label = "+ Add")
                    }
                )
                ShineHairline()
            }
        },
        snackbarHost = {
            s.snack?.let { msg ->
                Box(
                    Modifier.fillMaxWidth().padding(bottom = 16.dp, start = 16.dp, end = 16.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (s.snackError) MaterialTheme.colorScheme.error else AppColors.Green
                        )
                    ) {
                        Text(msg, color = Color.White,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                            fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    ) { padding ->
        if (s.loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        if (s.users.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Group, null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(48.dp))
                    Spacer(Modifier.height(12.dp))
                    Text("No team members", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text("Tap + to add a team member", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            return@Scaffold
        }

        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(s.users, key = { it.id }) { user ->
                UserCard(
                    user        = user,
                    roleLabel   = roleLabelFor(user, s.permSchema),
                    isSelf      = user.id == s.meId,
                    canManage   = s.canInvite,
                    onEdit      = { vm.clearForm(); editTarget = user },
                    onDelete    = { deleteTarget = user },
                    onReactivate = { vm.reactivate(user.id) },
                    onLeave     = { leaveConfirm = true },
                    onRejoin    = { vm.setOnTeam(true) },
                    onResendInvite = { vm.resendInvite(user.id) },
                )
            }
        }
    }

    // Add: role list
    if (picker) {
        AlertDialog(
            onDismissRequest = { picker = false },
            title = { Text("Add a person", fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TEAM_ROLES.forEach { r ->
                        AppButton(onClick = { startWith(r) }, label = "${labels[r] ?: r}  ·  Login", fillMaxWidth = true)
                    }
                    AppButton(onClick = { picker = false; onAddRosterTech() }, label = "Roster technician  ·  No login, jobs by text", fillMaxWidth = true)
                    val custom = s.permSchema?.customRoles ?: emptyList()
                    if (custom.isNotEmpty()) Text("Saved roles", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    custom.forEach { cr ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            AppButton(onClick = { startWith(cr.baseRole, cr) }, label = "${cr.name}  ·  ${labels[cr.baseRole] ?: cr.baseRole}", modifier = Modifier.weight(1f))
                            AppButton(onClick = { vm.deleteRole(cr.id) }, label = "Delete", labelColor = AppColors.Red)
                        }
                    }
                    AppButton(onClick = { startWith("newrole") }, label = "New role", fillMaxWidth = true, labelColor = AppColors.Blue)
                }
            },
            confirmButton = {},
            dismissButton = { AppButton(onClick = { picker = false }, label = "Cancel") },
        )
    }

    // Add: role setup screen
    addForm?.let { (mode, initial) ->
        val customName = s.permSchema?.customRoles?.firstOrNull { it.id == initial.customRoleId }?.name
        TeamMemberFormDialog(
            title    = if (mode == "newrole") "New role" else "New ${customName ?: labels[initial.role] ?: initial.role}",
            initial  = initial,
            saving   = s.saving,
            isNew    = true,
            newRoleMode = mode == "newrole",
            serverError = s.formError, onClearError = vm::clearForm,
            schema   = s.permSchema,
            labels   = labels,
            onDismiss = { addForm = null; com.ultimatepro.data.session.UnsavedWork.discarded() },
            onSaveRole = { name, base, pkg, onSaved -> vm.saveRole(name, base, pkg, onSaved) },
            onSave   = { form ->
                if (mode == "newrole") vm.saveRole(form.roleName, form.role, form.permissions) { addForm = null }
                else vm.create(form) { addForm = null }
            }
        )
    }

    // Edit
    editTarget?.let { user ->
        @Suppress("UNCHECKED_CAST")
        val overrides = com.ultimatepro.domain.model.flattenPerms(user.permissions as? Map<*, *>, user.permission_toggles as? Map<*, *>)
        TeamMemberFormDialog(
            title   = "Edit ${user.first_name}",
            initial = TeamMemberForm(
                firstName = user.first_name,
                lastName  = user.last_name,
                email     = user.email,
                phone     = user.phone ?: "",
                role      = user.role,
                sendInvite = false,
                color     = user.color,
                commissionPct = if (user.commission_pct != 0.0) user.commission_pct.toString() else "",
                hourlyRate = if (user.hourly_rate != 0.0) user.hourly_rate.toString() else "",
                customRoleId = user.custom_role_id,
                permissions = resolvePackage(s.permSchema, user.role, overrides),
            ),
            saving  = s.saving,
            isNew   = false,
            serverError = s.formError, serverNote = s.formNote, onClearError = vm::clearForm,
            onResetLink = if (user.id != s.meId && !user.invite_pending && user.is_active && s.canInvite) ({ vm.sendResetLink(user) }) else null,
            onConfirmPerson = { number, done -> vm.clearForm(); vm.confirmPerson(user, number, done) },
            isOwner = user.role == "owner",
            payUserId = if (s.canPay) user.id else null,
            workerType = user.worker_type,
            reminderChannels = user.reminder_channels,
            reminderMinutes = s.techReminderMinutes,
            schema  = s.permSchema,
            labels  = labels,
            onDismiss = { editTarget = null; com.ultimatepro.data.session.UnsavedWork.discarded() },
            onSaveRole = { name, base, pkg, onSaved -> vm.saveRole(name, base, pkg, onSaved) },
            onSave   = { form -> vm.update(user.id, form) { editTarget = null } }
        )
    }

    // Leave team confirm (QA#126)
    if (leaveConfirm) {
        AlertDialog(
            onDismissRequest = { leaveConfirm = false },
            title = { Text("Leave the team?") },
            text = { Text("You will no longer show as a team member or technician, and jobs can't be assigned to you. Your login, email, password and access stay the same. You can rejoin at any time.") },
            confirmButton = { AppButton(onClick = { leaveConfirm = false; vm.setOnTeam(false) }, label = "Leave team", labelColor = AppColors.Red) },
            dismissButton = { AppButton(onClick = { leaveConfirm = false }, label = "Cancel") },
        )
    }

    // Delete confirm
    deleteTarget?.let { user ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Remove Team Member?") },
            text  = { Text("${user.first_name} ${user.last_name} will be deactivated and lose app access.") },
            confirmButton = {
                AppButton(onClick = { vm.delete(user.id); deleteTarget = null }, label = "Remove", labelColor = AppColors.Red)
            },
            dismissButton = { AppButton(onClick = { deleteTarget = null }, label = "Cancel") }
        )
    }
}

// ─── User Card ────────────────────────────────────────────────────────────────

@Composable
private fun UserCard(
    user: User,
    roleLabel: String,
    isSelf: Boolean = false,
    canManage: Boolean = false,
    onResendInvite: () -> Unit = {},
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onReactivate: () -> Unit,
    onLeave: () -> Unit = {},
    onRejoin: () -> Unit = {},
) {
    val roleColor = when (user.role) {
        "owner"      -> AppColors.Purple
        "admin"      -> AppColors.Blue
        "manager"    -> AppColors.Green
        "technician" -> AppColors.Orange
        "dispatcher" -> Color(0xFF4338CA)
        "billing"    -> Color(0xFF0F766E)
        else         -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Avatar circle
            Box(
                modifier = Modifier.size(44.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = roleColor.copy(alpha = 0.15f),
                    modifier = Modifier.fillMaxSize()
                ) {}
                Text(
                    (user.first_name.firstOrNull() ?: '?').uppercaseChar().toString(),
                    fontWeight = FontWeight.Bold,
                    color = roleColor
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${user.first_name} ${user.last_name}", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(6.dp))
                    if (!user.is_active) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = Color(0xFFFEE2E2)
                        ) {
                            Text("Inactive", style = MaterialTheme.typography.labelSmall,
                                color = AppColors.Red,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                    }
                    if (!user.on_team) {   // QA#126
                        Spacer(Modifier.width(4.dp))
                        Surface(shape = RoundedCornerShape(4.dp), color = Color(0xFFF3F4F6)) {
                            Text("Not on team", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                    }
                    if (user.invite_pending) {
                        Spacer(Modifier.width(4.dp))
                        Surface(shape = RoundedCornerShape(4.dp), color = Color(0xFFFEF3C7)) {
                            Text("Not signed in yet", style = MaterialTheme.typography.labelSmall, color = Color(0xFF92400E),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                    }
                    if (isSelf) { Spacer(Modifier.width(4.dp)); Text("(you)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                Text(user.email, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                user.phone?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(4.dp))
                Surface(shape = RoundedCornerShape(4.dp), color = roleColor.copy(alpha = 0.12f)) {
                    Text(roleLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = roleColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
            }

            if (isSelf) {
                // QA#126: your own row (owner included): Edit, and Leave / Rejoin team.
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, "Edit my details", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (user.on_team) AppButton(onClick = onLeave, label = "Leave")
                else AppButton(onClick = onRejoin, label = "Rejoin")
            } else if (user.role != "owner" && canManage) {
                if (user.invite_pending) AppButton(onClick = onResendInvite, label = "Resend invite")
                if (!user.is_active) {
                    IconButton(onClick = onReactivate) {
                        Icon(Icons.Default.Refresh, "Reactivate", tint = AppColors.Blue)
                    }
                } else {
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, "Edit", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, "Remove", tint = AppColors.Red)
                    }
                }
            }
        }
    }
}

// ─── Role setup screen (form dialog) ──────────────────────────────────────────

@Composable
private fun TeamMemberFormDialog(
    title: String,
    initial: TeamMemberForm,
    saving: Boolean,
    isNew: Boolean,
    newRoleMode: Boolean = false,
    serverError: String? = null,
    serverNote: String? = null,
    onClearError: () -> Unit = {},
    onResetLink: (() -> Unit)? = null,
    isOwner: Boolean = false,
    onConfirmPerson: ((String, (String?) -> Unit) -> Unit)? = null,
    payUserId: String? = null,
    workerType: String? = null,   // 2026-12-19: W2 always charges through the company
    reminderChannels: Map<String, Any?>? = null,
    reminderMinutes: Int? = null,
    schema: PermSchema? = null,
    labels: Map<String, String> = FALLBACK_ROLE_LABELS,
    onDismiss: () -> Unit,
    onSaveRole: (name: String, baseRole: String, pkg: Map<String, String>, onSaved: (String) -> Unit) -> Unit,
    onSave: (TeamMemberForm) -> Unit,
) {
    var form by remember { mutableStateOf(initial) }
    var showPassword by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var saveAsName by remember { mutableStateOf<String?>(null) }
    // One profile per person: full pay setup on this screen, saved through the pay route.
    val payVm: com.ultimatepro.ui.payroll.TechSettingsViewModel? =
        if (payUserId != null) androidx.hilt.navigation.compose.hiltViewModel(key = "pay-$payUserId") else null
    val payState = payVm?.state?.collectAsState()?.value
    val payMethods = payVm?.methods?.collectAsState()?.value ?: emptyList()
    var paySaving by remember { mutableStateOf(false) }
    LaunchedEffect(payUserId) { if (payUserId != null) payVm?.loadPay(payUserId) }

    // If the schema arrives after the dialog opened, fill the package once.
    LaunchedEffect(schema) {
        if (schema != null && !isOwner && form.permissions.isEmpty()) form = form.copy(permissions = resolvePackage(schema, form.role))
    }
    val isCustom = !isOwner && form.customRoleId == null && diffPackage(schema, form.role, form.permissions) != null

    @Composable
    fun field(value: String, label: String, kb: KeyboardType = KeyboardType.Text, mod: Modifier = Modifier.fillMaxWidth(), on: (String) -> Unit) =
        OutlinedTextField(value = value, onValueChange = on, label = { Text(label) }, modifier = mod,
            shape = RoundedCornerShape(12.dp), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = kb))

    @Composable
    fun roleDropdown() {
        var expanded by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
            OutlinedTextField(
                value = labels[form.role] ?: form.role, onValueChange = {}, readOnly = true,
                label = { Text(if (newRoleMode) "Start from" else "Role") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier.fillMaxWidth().menuAnchor(), shape = RoundedCornerShape(12.dp)
            )
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                TEAM_ROLES.forEach { r ->
                    DropdownMenuItem(text = { Text(labels[r] ?: r) }, onClick = {
                        // A new role re-fills the package and clears any saved role.
                        form = form.copy(role = r, customRoleId = null, permissions = resolvePackage(schema, r))
                        expanded = false
                    })
                }
            }
        }
    }

    var confirmThem by remember { mutableStateOf(false) }
    if (confirmThem) ConfirmThemDialog(form.firstName, onConfirmPerson!!) { confirmThem = false }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
            Column(Modifier.semantics { testTagsAsResourceId = true }) {
            // Above the scrolling part, so it shows wherever the form is scrolled to.
            error.ifEmpty { serverError.orEmpty() }.takeIf { it.isNotEmpty() }?.let {
                Surface(color = AppColors.Red.copy(alpha = 0.10f), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).testTag("form-error")) {
                    Text(it, color = AppColors.Red, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(10.dp))
                }
            }
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (newRoleMode) {
                    field(form.roleName, "Role name *") { form = form.copy(roleName = it) }
                    roleDropdown()
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        field(form.firstName, "First name *", mod = Modifier.weight(1f)) { form = form.copy(firstName = it) }
                        field(form.lastName, "Last name *", mod = Modifier.weight(1f)) { form = form.copy(lastName = it) }
                    }
                    if (isNew) field(form.email, "Email *", KeyboardType.Email) { form = form.copy(email = it) }
                    else Column {
                        Text("Email", style = MaterialTheme.typography.labelMedium)
                        Text(form.email, style = MaterialTheme.typography.bodyMedium)
                        Text("Their own sign-in. Only they can change their email and password, in My Account.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        onResetLink?.let { AppButton(onClick = it, label = "Send password reset link", modifier = Modifier.padding(top = 8.dp)) }
                        if (onResetLink != null && onConfirmPerson != null) AppButton(onClick = { confirmThem = true }, label = "Confirm it is them", modifier = Modifier.padding(top = 8.dp))
                        serverNote?.let { Text(it, color = AppColors.Green, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
                    }
                    field(form.phone, "Phone", KeyboardType.Phone) { form = form.copy(phone = it) }
                    if (!isOwner) {
                        roleDropdown()
                        if (isCustom) Text("Custom: changed from the ${labels[form.role] ?: form.role} package.",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                if (isOwner) {
                    Surface(color = AppColors.Blue.copy(alpha = 0.10f), shape = RoundedCornerShape(10.dp)) {
                        Text("Owner has every permission. It cannot be changed.",
                            modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                    }
                } else if (schema != null && form.permissions.isNotEmpty()) {
                    Text("Permissions (tap a section to adjust)", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                    // Changing a switch by hand makes the person Custom (clears the saved role).
                    PermissionPackageEditor(schema, form.permissions, role = form.role, workerType = if (isNew || newRoleMode) null else workerType) { form = form.copy(permissions = it, customRoleId = null) }
                    if (!newRoleMode) {
                        val n = saveAsName
                        if (n == null) AppButton(onClick = { saveAsName = "" }, label = "Save as new role", fillMaxWidth = true)
                        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            field(n, "Role name, e.g. Senior tech", mod = Modifier.weight(1f)) { saveAsName = it }
                            AppButton(onClick = {
                                onSaveRole(n, form.role, form.permissions) { id -> form = form.copy(customRoleId = id.ifBlank { null }); saveAsName = null }
                            }, label = "Save role")
                        }
                    }
                }

                if (payVm != null && payState != null && !payState.loading) {
                    Surface(shape = RoundedCornerShape(12.dp), border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Pay setup", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                            com.ultimatepro.ui.payroll.PayFields(payState, payVm)
                            OutlinedTextField(payState.reimbNote, { v -> payVm.update { copy(reimbNote = v) } }, label = { Text("Pay arrangement notes") },
                                minLines = 2, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
                            if (payMethods.isNotEmpty()) {
                                // David 2026-12-16: card fee per person. Blank = the company fee (shown as the hint).
                                Text("Card fee for this person", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                Text("Leave blank to use the company fee. A number here replaces the company fee for this person only.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                payMethods.filter { it["fee_allowed"] != false }.forEach { m ->
                                    val key = m["key"]?.toString() ?: return@forEach
                                    val f = (m["fee_pct"] as? Number)?.toDouble() ?: m["fee_pct"]?.toString()?.toDoubleOrNull() ?: 0.0
                                    val companyPct = if (f == Math.floor(f)) f.toLong().toString() else f.toString()
                                    OutlinedTextField(payState.feeOverrides[key] ?: "", { v -> payVm.setFeeOverride(key, v.filter { c -> c.isDigit() || c == '.' }) },
                                        label = { Text("${m["label"] ?: key} % (company $companyPct%)") }, placeholder = { Text("Company fee") },
                                        singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
                                }
                            }
                        }
                    }
                }
                if (!newRoleMode) {
                    if (isNew) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        field(form.commissionPct, "Commission %", KeyboardType.Decimal, Modifier.weight(1f)) { form = form.copy(commissionPct = it) }
                        field(form.hourlyRate, "Hourly rate $", KeyboardType.Decimal, Modifier.weight(1f)) { form = form.copy(hourlyRate = it) }
                    }
                    if (!isNew && (reminderChannels != null || reminderMinutes != null)) {
                        val on = listOf("push" to "Push", "email" to "Email", "text" to "Text").filter { reminderChannels?.get(it.first) == true }.joinToString(", ") { it.second }
                        val line = when {
                            reminderMinutes == 0 -> "Off"
                            reminderMinutes == null -> if (on.isEmpty()) "Off" else "by $on"
                            on.isEmpty() -> "${techReminderLabel(reminderMinutes)}, no Push, Email or Text picked"
                            else -> "${techReminderLabel(reminderMinutes)}, by $on"
                        }
                        Column(Modifier.testTag("reminder-line")) {
                            Text("Reminder before each job: $line", style = MaterialTheme.typography.bodyMedium)
                            Text("Change the time in Settings > Notifications. Each person picks Push, Email or Text in their own Notifications.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text("Map color", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MAP_COLORS.forEach { c ->
                            val col = Color(android.graphics.Color.parseColor(c))
                            Surface(
                                shape = RoundedCornerShape(50), color = col,
                                border = androidx.compose.foundation.BorderStroke(if (form.color.equals(c, true)) 3.dp else 1.dp,
                                    if (form.color.equals(c, true)) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.size(32.dp),
                                onClick = { form = form.copy(color = c) },
                            ) {}
                        }
                    }
                    if (isNew) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Email a login invite", Modifier.weight(1f))
                            com.ultimatepro.ui.common.AppSwitch(checked = form.sendInvite, onCheckedChange = { form = form.copy(sendInvite = it) })
                        }
                    }
                    if (isNew && !form.sendInvite) {
                        OutlinedTextField(
                            value = form.password,
                            onValueChange = { form = form.copy(password = it) },
                            label = { Text("First password *") },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            singleLine = true,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        )
                    }
                }
            }
            }
        },
        confirmButton = {
            AppButton(
                onClick = {
                    onClearError()
                    when {
                        newRoleMode && form.roleName.isBlank() -> error = "Give the role a name"
                        newRoleMode -> { error = ""; onSave(form) }
                        form.firstName.isBlank() -> error = "First name is required"
                        form.lastName.isBlank()  -> error = "Last name is required"
                        form.email.isBlank()     -> error = "Email is required"
                        isNew && !form.sendInvite && form.password.length < 8 -> error = "Set a password (8 or more characters) or send a login invite"
                        payVm != null && payUserId != null && payVm.payDirty() -> {
                            error = ""; paySaving = true
                            payVm.savePay(payUserId) { err -> paySaving = false; if (err == null) onSave(form) else error = "Pay setup not saved: $err" }
                        }
                        else -> { error = ""; onSave(form) }
                    }
                },
                label = if (newRoleMode) "Save role" else if (isNew) "Add" else "Save",
                enabled = !saving && !paySaving, loading = saving || paySaving, labelColor = AppColors.Blue,
            )
        },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") }
    )
}

@Composable
private fun ConfirmThemDialog(first: String, onConfirm: (String, (String?) -> Unit) -> Unit, onClose: () -> Unit) {
    var number by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Confirm it is them") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("For someone who reset their password and has no phone for the code. Speak with $first yourself, in person or on a number you know, and ask for the number on their screen. It opens only your company for them.",
                    style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = AppColors.Red, style = MaterialTheme.typography.bodySmall) }
                OutlinedTextField(number, { number = it }, label = { Text("Number on their screen") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number))
            }
        },
        confirmButton = { AppButton(onClick = { busy = true; error = null; onConfirm(number) { e -> busy = false; if (e == null) onClose() else error = e } }, label = "Yes, it is them", enabled = number.isNotBlank() && !busy, loading = busy) },
        dismissButton = { AppButton(onClick = onClose, label = "Cancel", enabled = !busy) },
    )
}
