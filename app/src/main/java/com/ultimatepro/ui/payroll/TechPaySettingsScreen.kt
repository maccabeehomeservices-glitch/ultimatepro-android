package com.ultimatepro.ui.payroll

import com.ultimatepro.util.asDouble

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.*
import com.ultimatepro.ui.common.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.vector.ImageVector

data class TechProfileState(
    val loading:Boolean=true, val saving:Boolean=false, val sending:Boolean=false,
    val error:String?=null, val message:String?=null,
    val firstName:String="", val lastName:String="",
    val email:String="", val phone:String="", val phone2:String="",
    val address:String="", val city:String="", val stateCode:String="", val zip:String="",
    val emergencyName:String="", val emergencyPhone:String="",
    val workerType:String="employee", val materialPolicy:String="company_supplied",
    val commissionPct:String="0", val hourlyRate:String="0", val subPct:String="0",
    val preferredPay:String="check", val reimbNote:String="", val internalNotes:String="",
    // David's 93: team member pay setup (roster techs and partners stay percentage only).
    val payType:String="commission", val baseSalary:String="", val payPeriod:String="monthly",
    val deductParts:Boolean=true, val deductFees:Boolean=true, val splitTax:String="company",
    // David's answer 3 (2026-12-16): with a fixed tech $ on a job, add commission / hourly on top.
    val fixedAddCommission:Boolean=true, val fixedAddHourly:Boolean=true,
    // David 2026-12-16: card fee per person, by payment method key. Blank = the company fee.
    val feeOverrides:Map<String,String> = emptyMap()
)

@HiltViewModel
class TechSettingsViewModel @Inject constructor(private val repo:CrmRepository):ViewModel(){
    private val _s=MutableStateFlow(TechProfileState()); val state=_s.asStateFlow()

    fun load(userId:String){viewModelScope.launch{_s.update{it.copy(loading=true)}
        when(val r=repo.getUser(userId)){
            is Result.Success->{val u=r.data; _s.update{it.copy(firstName=u.first_name,lastName=u.last_name,email=u.email,phone=u.phone?:"",phone2=u.phone2?:"",address=u.address?:"",city=u.city?:"",stateCode=u.state?:"",zip=u.zip?:"",emergencyName=u.emergency_name?:"",emergencyPhone=u.emergency_phone?:"",workerType=u.worker_type?:"employee",materialPolicy=u.material_policy?:"company_supplied",commissionPct=u.commission_pct.toString(),hourlyRate=u.hourly_rate.toString(),subPct=u.sub_pct.toString(),preferredPay=u.preferred_pay_method?:"check",internalNotes=u.internal_notes?:"")}}
            is Result.Error->_s.update{it.copy(loading=false,error=r.message)}
        }
        readPay(userId)
        _s.update{it.copy(loading=false)}
    }}

    // One profile per person: the team member screen shows these pay fields too and saves them
    // through the pay route only (same as web).
    private val _methods=MutableStateFlow<List<Map<String,Any?>>>(emptyList()); val methods=_methods.asStateFlow()
    private var paySnapshot:Map<String,Any?>?=null
    fun loadPay(userId:String){viewModelScope.launch{_s.update{it.copy(loading=true)}
        readPay(userId); paySnapshot=payMap(_s.value)
        _methods.value=repo.getPaymentMethods().filter{it["enabled"]!=false}
        _s.update{it.copy(loading=false)}
    }}
    fun payDirty():Boolean = paySnapshot!=null && payMap(_s.value)!=paySnapshot
    fun savePay(userId:String,onDone:(String?)->Unit){viewModelScope.launch{
        when(val r=repo.updateTechPaySettings(userId,payMap(_s.value))){
            is Result.Success->{paySnapshot=payMap(_s.value);onDone(null)}
            is Result.Error->onDone(r.message)
        }
    }}
    private fun payMap(s:TechProfileState)=mapOf("worker_type" to s.workerType,"pay_type" to s.payType,"base_salary" to s.baseSalary.toDoubleOrNull(),"pay_period" to s.payPeriod,"deduct_parts" to s.deductParts,"deduct_fees" to s.deductFees,"split_tax" to s.splitTax,"fixed_add_commission" to s.fixedAddCommission,"fixed_add_hourly" to s.fixedAddHourly,"commission_pct" to s.commissionPct.toDoubleOrNull(),"hourly_rate" to s.hourlyRate.toDoubleOrNull(),"sub_pct" to s.subPct.toDoubleOrNull(),"reimbursement_note" to s.reimbNote.ifBlank{null},"fee_overrides" to feeMap(s))

    private suspend fun readPay(userId:String){
        // QA#44: GET /users/:id doesn't return the pay fields; read them from the pay route.
        // NUMERIC values arrive as strings ("37.50"), so parse with asDouble.
        val p=repo.getTechPaySettings(userId)
        if(p is Result.Success){val m=p.data; _s.update{it.copy(
            workerType=m["worker_type"]?.toString()?:it.workerType,
            materialPolicy=m["material_policy"]?.toString()?:it.materialPolicy,
            commissionPct=m["commission_pct"].asDouble()?.let{v->fmtPct(v)}?:it.commissionPct,
            hourlyRate=m["hourly_rate"].asDouble()?.let{v->fmtPct(v)}?:it.hourlyRate,
            subPct=m["sub_pct"].asDouble()?.let{v->fmtPct(v)}?:it.subPct,
            reimbNote=m["reimbursement_note"]?.toString()?:it.reimbNote,
            payType=m["pay_type"]?.toString() ?: when(m["pay_model"]?.toString()){"combination"->"hourly_commission";"hourly"->"hourly";else->if((m["hourly_rate"].asDouble()?:0.0)>0 && (m["commission_pct"].asDouble()?:0.0)==0.0)"hourly" else "commission"},
            baseSalary=m["base_salary"].asDouble()?.let{v->fmtPct(v)}?:"",
            payPeriod=m["pay_period"]?.toString()?:"monthly",
            deductParts=m["deduct_parts"]!=false, deductFees=m["deduct_fees"]!=false, splitTax=m["split_tax"]?.toString()?:"company",
            fixedAddCommission=m["fixed_add_commission"]!=false, fixedAddHourly=m["fixed_add_hourly"]!=false,
            feeOverrides=(m["fee_overrides"] as? Map<*,*>)?.mapNotNull{(k,v)->v.asDouble()?.let{d->k.toString() to fmtPct(d)}}?.toMap()?:emptyMap())}}
    }

    // The whole map goes every time (the server replaces it); blank entries are left out.
    private fun feeMap(s:TechProfileState):Map<String,Double> = s.feeOverrides.mapNotNull{(k,v)->v.trim().toDoubleOrNull()?.let{k to it}}.toMap()
    fun setFeeOverride(key:String,v:String){ _s.update{it.copy(feeOverrides=it.feeOverrides+(key to v))} }

    // 37.5 -> "37.5", 40.0 -> "40"
    private fun fmtPct(v:Double):String = if(v==Math.floor(v)) v.toLong().toString() else v.toString()

    fun save(userId:String,onDone:()->Unit){viewModelScope.launch{_s.update{it.copy(saving=true)}
        val s=_s.value
        val data = mapOf("first_name" to s.firstName,"last_name" to s.lastName,"email" to s.email,"phone" to s.phone.ifBlank{null},"phone2" to s.phone2.ifBlank{null},"address" to s.address.ifBlank{null},"city" to s.city.ifBlank{null},"state" to s.stateCode.ifBlank{null},"zip" to s.zip.ifBlank{null},"emergency_name" to s.emergencyName.ifBlank{null},"emergency_phone" to s.emergencyPhone.ifBlank{null},"worker_type" to s.workerType,"commission_pct" to s.commissionPct.toDoubleOrNull(),"hourly_rate" to s.hourlyRate.toDoubleOrNull(),"sub_pct" to s.subPct.toDoubleOrNull(),"preferred_pay_method" to s.preferredPay,"reimbursement_note" to s.reimbNote.ifBlank{null},"internal_notes" to s.internalNotes.ifBlank{null})
        // QA#44: PUT /users/:id silently dropped worker_type, material_policy, sub_pct and the
        // other pay fields while saying "Profile saved". Profile -> /users/:id, pay -> the
        // registered /payroll/tech-settings/:id; report success only when both saved.
        val pay = mapOf("worker_type" to s.workerType,"pay_type" to s.payType,"base_salary" to s.baseSalary.toDoubleOrNull(),"pay_period" to s.payPeriod,"deduct_parts" to s.deductParts,"deduct_fees" to s.deductFees,"split_tax" to s.splitTax,"fixed_add_commission" to s.fixedAddCommission,"fixed_add_hourly" to s.fixedAddHourly,"commission_pct" to s.commissionPct.toDoubleOrNull(),"hourly_rate" to s.hourlyRate.toDoubleOrNull(),"sub_pct" to s.subPct.toDoubleOrNull(),"reimbursement_note" to s.reimbNote.ifBlank{null},"fee_overrides" to feeMap(s))
        val profileOk = repo.saveUserProfile(userId,data) is Result.Success
        val payOk = profileOk && repo.updateTechPaySettings(userId,pay) is Result.Success
        if(profileOk && payOk){_s.update{it.copy(saving=false,message="Profile saved")};onDone()}
        else _s.update{it.copy(saving=false,error=if(!profileOk)"Failed to save profile" else "Failed to save pay settings")}
    }}

    // P2.5: payroll send-report removed — it POSTed to the phantom
    // payroll/send-report/{userId} (no such backend route). Rebuild against the
    // real POST /reports/tech/:userId/send (needs from/to, not period) if wanted.

    fun update(block:TechProfileState.()->TechProfileState){_s.update(block)}
    fun clearMessages(){_s.update{it.copy(error=null,message=null)}}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TechPaySettingsScreen(userId:String, onBack:()->Unit, vm:TechSettingsViewModel= hiltViewModel()){
    val state by vm.state.collectAsState()
    val snack=remember{SnackbarHostState()}
    var tab by remember{mutableIntStateOf(0)}
    LaunchedEffect(userId){vm.load(userId)}
    LaunchedEffect(state.message){if(state.message!=null){snack.showSnackbar(state.message!!);vm.clearMessages()}}
    LaunchedEffect(state.error){if(state.error!=null){snack.showSnackbar(state.error!!);vm.clearMessages()}}

    Scaffold(snackbarHost={SnackbarHost(snack)},topBar={Column{TopAppBar(
        title={Column{Text(if(state.firstName.isNotBlank())"${state.firstName} ${state.lastName}".trim() else "Tech Profile",fontWeight=FontWeight.Bold);Text("Profile & Pay Settings",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}},
        navigationIcon={IconButton(onClick=onBack){Icon(Icons.Default.ArrowBack,null)}},
        actions={
            com.ultimatepro.ui.common.AppButton(onClick={vm.save(userId,onBack)},label="Save",enabled=!state.saving,loading=state.saving)   // David's 73
        }
    );ShineHairline()}}){padding->
        if(state.loading){LoadingView();return@Scaffold}
        Column(Modifier.fillMaxSize().padding(padding)){
            TabRow(selectedTabIndex=tab){listOf("Contact","Pay").forEachIndexed{i,l->Tab(selected=tab==i,onClick={tab=i},text={ com.ultimatepro.ui.common.FitText(l) })}}
            when(tab){0->ContactTab(state,vm);else->PayRateTab(state,vm)}
        }
    }
}

@Composable
private fun ContactTab(s:TechProfileState,vm:TechSettingsViewModel){
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
        SectionLabel("FULL NAME")
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
            OutlinedTextField(s.firstName,{vm.update{copy(firstName=it)}},label={Text("First *")},singleLine=true,modifier=Modifier.weight(1f),shape=RoundedCornerShape(12.dp))
            OutlinedTextField(s.lastName,{vm.update{copy(lastName=it)}},label={Text("Last")},singleLine=true,modifier=Modifier.weight(1f),shape=RoundedCornerShape(12.dp))
        }
        SectionLabel("CONTACT")
        OutlinedTextField(s.email,{vm.update{copy(email=it)}},label={Text("Email *")},leadingIcon={Icon(Icons.Default.Email,null)},singleLine=true,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Email))
        OutlinedTextField(s.phone,{vm.update{copy(phone=it)}},label={Text("Phone (Primary)")},leadingIcon={Icon(Icons.Default.Phone,null)},singleLine=true,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Phone))
        OutlinedTextField(s.phone2,{vm.update{copy(phone2=it)}},label={Text("Phone (Secondary)")},leadingIcon={Icon(Icons.Default.Phone,null)},singleLine=true,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Phone))
        SectionLabel("HOME ADDRESS")
        Text("Used on payroll reports and 1099 forms.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(s.address,{vm.update{copy(address=it)}},label={Text("Street Address")},singleLine=true,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp))
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedTextField(s.city,{vm.update{copy(city=it)}},label={Text("City")},singleLine=true,modifier=Modifier.weight(2f),shape=RoundedCornerShape(12.dp))
            OutlinedTextField(s.stateCode,{vm.update{copy(stateCode=it)}},label={Text("ST")},singleLine=true,modifier=Modifier.weight(1f),shape=RoundedCornerShape(12.dp))
            OutlinedTextField(s.zip,{vm.update{copy(zip=it)}},label={Text("ZIP")},singleLine=true,modifier=Modifier.weight(1f),shape=RoundedCornerShape(12.dp),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
        }
        SectionLabel("EMERGENCY CONTACT")
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
            OutlinedTextField(s.emergencyName,{vm.update{copy(emergencyName=it)}},label={Text("Name")},singleLine=true,modifier=Modifier.weight(1f),shape=RoundedCornerShape(12.dp))
            OutlinedTextField(s.emergencyPhone,{vm.update{copy(emergencyPhone=it)}},label={Text("Phone")},singleLine=true,modifier=Modifier.weight(1f),shape=RoundedCornerShape(12.dp),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Phone))
        }
        SectionLabel("INTERNAL NOTES (Owner only)")
        OutlinedTextField(s.internalNotes,{vm.update{copy(internalNotes=it)}},label={Text("Notes")},minLines=3,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp),placeholder={Text("Performance notes, agreements, equipment assigned...")})
        Spacer(Modifier.height(80.dp))
    }
}

@Composable
private fun PayRateTab(s:TechProfileState,vm:TechSettingsViewModel){
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)){
        PayFields(s,vm)
        SectionLabel("PREFERRED PAYMENT METHOD")
        LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            items(listOf("check" to "Check","cash" to "Cash","zelle" to "Zelle","venmo" to "Venmo","direct_deposit" to "Direct Deposit","other" to "Other")){(v,l)->FilterChip(selected=s.preferredPay==v,onClick={vm.update{copy(preferredPay=v)}},label={Text(l)})}
        }
        SectionLabel("PAY ARRANGEMENT NOTES")
        OutlinedTextField(s.reimbNote,{vm.update{copy(reimbNote=it)}},label={Text("Notes")},minLines=2,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp),placeholder={Text("e.g. Reimbursed via Zelle same day as job")})
        Spacer(Modifier.height(80.dp))
    }
}

/** Worker type, pay type, rates, parts/fees and tax switches. No scrolling of its own. */
@Composable
fun PayFields(s:TechProfileState,vm:TechSettingsViewModel){
    Column(verticalArrangement=Arrangement.spacedBy(14.dp)){
        SectionLabel("WORKER TYPE")
        listOf("employee" to "Employee (W-2)","subcontractor" to "Subcontractor (1099)").forEach{(v,l)->
            Card(onClick={vm.update{copy(workerType=v)}},Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp),
                colors=CardDefaults.cardColors(containerColor=if(s.workerType==v)AppColors.Blue.copy(.1f) else MaterialTheme.colorScheme.surface),
                border=if(s.workerType==v)androidx.compose.foundation.BorderStroke(2.dp,AppColors.Blue) else null){
                Row(Modifier.padding(14.dp),verticalAlignment=Alignment.CenterVertically){
                    RadioButton(selected=s.workerType==v,onClick={vm.update{copy(workerType=v)}})
                    Spacer(Modifier.width(8.dp));Text(l,fontWeight=if(s.workerType==v)FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
        if(s.workerType=="employee"){
            SectionLabel("PAY TYPE")
            listOf("commission" to "Commission only","hourly" to "Hourly","hourly_commission" to "Hourly plus commission","salary" to "Salary","salary_commission" to "Salary plus commission").forEach{(v,l)->
                AppButton(onClick={vm.update{copy(payType=v)}},label=(if(s.payType==v)"✓ " else "")+l,fillMaxWidth=true,
                    labelColor=if(s.payType==v)AppColors.Blue else androidx.compose.ui.graphics.Color(0xFF1D1C18))
            }
            val hasCommission = s.payType in listOf("commission","hourly_commission","salary_commission")
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                if(s.payType in listOf("hourly","hourly_commission"))
                    OutlinedTextField(s.hourlyRate,{vm.update{copy(hourlyRate=it)}},label={Text("Hourly ($)")},singleLine=true,modifier=Modifier.weight(1f),shape=RoundedCornerShape(12.dp),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
                if(hasCommission)
                    OutlinedTextField(s.commissionPct,{vm.update{copy(commissionPct=it)}},label={Text("Commission (%)")},singleLine=true,modifier=Modifier.weight(1f),shape=RoundedCornerShape(12.dp),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
            }
            if(s.payType in listOf("salary","salary_commission")){
                OutlinedTextField(s.baseSalary,{vm.update{copy(baseSalary=it)}},label={Text("Salary ($ per period)")},singleLine=true,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
                Text("Pay period",style=MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    listOf("weekly" to "Weekly","biweekly" to "Every 2 weeks","monthly" to "Monthly").forEach{(v,l)->
                        AppButton(onClick={vm.update{copy(payPeriod=v)}},label=(if(s.payPeriod==v)"✓ " else "")+l,modifier=Modifier.weight(1f),
                            labelColor=if(s.payPeriod==v)AppColors.Blue else androidx.compose.ui.graphics.Color(0xFF1D1C18))
                    }
                }
            }
            if(hasCommission){
                Text("Before the commission is worked out, take off",style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text("Parts",Modifier.weight(1f));AppSwitch(checked=s.deductParts,onCheckedChange={v->vm.update{copy(deductParts=v)}})}
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text("Card fees",Modifier.weight(1f));AppSwitch(checked=s.deductFees,onCheckedChange={v->vm.update{copy(deductFees=v)}})}
                // David's item 97: follow the company's tax-in-split setting or override it for this person.
                Text("Tax in the split",style=MaterialTheme.typography.labelMedium)
                listOf("company" to "Company setting","off" to "Take tax off","in" to "Keep tax in").forEach{(v,l)->
                    AppButton(onClick={vm.update{copy(splitTax=v)}},label=(if(s.splitTax==v)"✓ " else "")+l,fillMaxWidth=true,
                        labelColor=if(s.splitTax==v)AppColors.Blue else androidx.compose.ui.graphics.Color(0xFF1D1C18))
                }
            }
            // David's answer 3 (2026-12-16): a fixed tech $ on a job adds these on top unless turned off here.
            val hasHourlyPay = s.payType in listOf("hourly","hourly_commission")
            if(hasCommission || hasHourlyPay){
                Text("When a job has a fixed tech \$, also pay",style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.SemiBold)
                if(hasCommission) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text("Commission on top",Modifier.weight(1f));AppSwitch(checked=s.fixedAddCommission,onCheckedChange={v->vm.update{copy(fixedAddCommission=v)}})}
                if(hasHourlyPay) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text("Hourly pay on top",Modifier.weight(1f));AppSwitch(checked=s.fixedAddHourly,onCheckedChange={v->vm.update{copy(fixedAddHourly=v)}})}
            }
        } else {
            SectionLabel("SUBCONTRACTOR RATE")
            OutlinedTextField(s.subPct,{vm.update{copy(subPct=it)}},label={Text("% of the job after parts and fees")},leadingIcon={Icon(Icons.Default.Percent,null)},singleLine=true,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
            val p=s.subPct.toDoubleOrNull()?:0.0
            Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(10.dp),colors=CardDefaults.cardColors(containerColor=AppColors.Blue.copy(.07f))){Text("On a \$1,000 job with no parts or fees: sub gets ${formatMoney(1000.0*p/100)}, company keeps ${formatMoney(1000.0*(1-p/100))}. Parts and fees come off first.",style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(12.dp))}
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text("With a fixed \$ on a job, add his % on top",Modifier.weight(1f));AppSwitch(checked=s.fixedAddCommission,onCheckedChange={v->vm.update{copy(fixedAddCommission=v)}})}
        }
    }
}

// David's 93: the material policy choice is gone; parts and card fees come off per the switches above.

// P2.5: SendReportDialog removed with the phantom payroll/send-report path.
