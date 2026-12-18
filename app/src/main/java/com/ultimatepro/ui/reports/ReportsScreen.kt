package com.ultimatepro.ui.reports
import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import androidx.compose.foundation.clickable; import androidx.compose.foundation.layout.*; import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape; import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons; import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*; import androidx.compose.runtime.*
import androidx.compose.ui.Alignment; import androidx.compose.ui.Modifier; import androidx.compose.ui.platform.LocalContext; import androidx.compose.ui.text.font.FontWeight; import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel; import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.*; import com.ultimatepro.domain.model.DashboardResponse; import com.ultimatepro.domain.model.SourceReport
import com.ultimatepro.ui.common.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*; import kotlinx.coroutines.launch
import javax.inject.Inject
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.testTag
data class ReportRange(val id:String, val from:String, val to:String)
// David 2026-12-18 (2): one period chip list everywhere (Reports, Payroll, the roster report and the
// team pay statement), Uleadz style, weeks Monday to Sunday. Same as web src/lib/reportPeriods.js.
val REPORT_CHIPS = listOf("today" to "Today","this_week" to "This Week","last_week" to "Last Week","this_month" to "This Month","last_month" to "Last Month","ytd" to "YTD","custom" to "Custom")
fun reportChipLabel(id:String):String = REPORT_CHIPS.firstOrNull{it.first==id}?.second ?: "Custom"
/** Dates for a chip: This Week = this Monday to today, Last Week = last Monday to last Sunday,
 *  This Month = the 1st to today, Last Month = all of last month, YTD = Jan 1 to today. */
fun reportPeriod(id:String):Pair<String,String>{
    val today=java.time.LocalDate.now()
    val monday=today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
    return when(id){
        "today"->today.toString() to today.toString()
        "this_week"->monday.toString() to today.toString()
        "last_week"->monday.minusDays(7).toString() to monday.minusDays(1).toString()
        "last_month"->{ val f=today.withDayOfMonth(1).minusMonths(1); f.toString() to f.withDayOfMonth(f.lengthOfMonth()).toString() }
        "ytd"->today.withDayOfYear(1).toString() to today.toString()
        else->today.withDayOfMonth(1).toString() to today.toString()   // this_month (custom keeps its own dates)
    }
}
data class TechReportRow(val id:String, val name:String, val isRoster:Boolean, val workerType:String?, val jobs:Int, val balance:Double)
private fun rNum(v:Any?):Double = when(v){ is Number->v.toDouble(); is String->v.toDoubleOrNull()?:0.0; else->0.0 }
@HiltViewModel
class ReportsViewModel @Inject constructor(private val repo:CrmRepository):ViewModel(){
    private val _r=MutableStateFlow<DashboardResponse?>(null); val report=_r.asStateFlow()
    private val _l=MutableStateFlow(true); val loading=_l.asStateFlow()
    private val _sources=MutableStateFlow<SourceReport?>(null); val sources=_sources.asStateFlow()
    private val _sourcesLoading=MutableStateFlow(false); val sourcesLoading=_sourcesLoading.asStateFlow()
    private val _exportMsg=MutableSharedFlow<String>(); val exportMsg=_exportMsg.asSharedFlow()
    // QA#94: one period for the Sources report and every CSV, same chips as web Reports.
    private val _range=MutableStateFlow(ReportRange("this_month", reportPeriod("this_month").first, reportPeriod("this_month").second)); val range=_range.asStateFlow()
    fun setRange(id:String, from:String?=null, to:String?=null){
        val (f,t)= if(id=="custom") (from ?: _range.value.from) to (to ?: _range.value.to) else reportPeriod(id)
        _range.value=ReportRange(id,f,t); loadSources(); loadPeriod()
    }
    init{load();loadSources();loadPeriod()}
    // David 2026-12-18 (2): parity with web Reports. Revenue tiles for the period (Total Revenue,
    // Payments, Cash, Card + Online, from /reports/revenue rows), every technician's own report
    // (team and roster, the same payroll/summary Payroll > By Tech uses) and the Partners list.
    private val _revenue=MutableStateFlow<List<Map<String,Any>>?>(null); val revenue=_revenue.asStateFlow()
    private val _techRows=MutableStateFlow<List<TechReportRow>?>(null); val techRows=_techRows.asStateFlow()
    private val _partners=MutableStateFlow<List<Pair<String,String>>>(emptyList()); val partners=_partners.asStateFlow()
    fun loadPeriod(){viewModelScope.launch{
        val perms=repo.getMyPermissions().ifEmpty{repo.getStoredPermissions()}
        val f=_range.value.from; val t=_range.value.to
        _revenue.value= if(com.ultimatepro.domain.model.canDo(perms,"financial_reports")) (repo.getRevenueReport(f,t) as? Result.Success)?.data else null
        _techRows.value= if(com.ultimatepro.domain.model.canPermission(perms,"accounting_earnings","view")) {
            @Suppress("UNCHECKED_CAST")
            ((repo.getPayrollSummary(mapOf("from" to f,"to" to t)) as? Result.Success)?.data?.get("techs") as? List<Map<String,Any?>>)
                ?.filter{it["is_source"]!=true}?.map{m->TechReportRow(
                    id=m["id"]?.toString().orEmpty(),
                    name="${m["first_name"] ?: ""} ${m["last_name"]?.toString()?.takeUnless{it=="(Roster)"} ?: ""}".trim().ifBlank{"Tech"},   // the row says Roster already
                    isRoster=m["is_roster"]==true, workerType=m["worker_type"]?.toString(),
                    jobs=rNum(m["jobs_count"]).toInt(), balance=rNum(m["balance_owed"]))}
        } else null
        if(_partners.value.isEmpty()) (repo.getConnections() as? Result.Success)?.data?.let{l->
            _partners.value=l.filter{it["status"]=="active"}.map{(it["id"]?.toString().orEmpty()) to (it["partner_name"]?.toString() ?: "Partner")}}
    }}
    fun load(){viewModelScope.launch{_l.value=true;when(val r=repo.getDashboardReport()){is Result.Success->_r.value=r.data;else->{}};_l.value=false}}
    // David's 102 D (item 15): the Job Sources card only with "See source rates" (web hides its Sources tab; the server refuses).
    fun loadSources(){viewModelScope.launch{if(!com.ultimatepro.domain.model.canDo(repo.getMyPermissions().ifEmpty{repo.getStoredPermissions()},"see_source_rates")){_sources.value=null;return@launch};_sourcesLoading.value=true;when(val r=repo.getSourceReport(_range.value.from, _range.value.to)){is Result.Success->_sources.value=r.data;else->{}};_sourcesLoading.value=false}}
    // Every export: format "pdf" or "csv" (ExportChoiceButton), saved to Downloads with the right extension.
    fun exportRevenue(context:Context, format:String="csv")=runExport(context,"revenue-report",format){repo.exportRevenueCsv(_range.value.from,_range.value.to,format)}
    fun exportJobs(context:Context, format:String="csv")=runExport(context,"jobs-report",format){repo.exportJobsCsv(_range.value.from,_range.value.to,format)}
    fun exportEarnings(context:Context, format:String="csv")=runExport(context,"earnings-report",format){repo.exportEarningsCsv(_range.value.from,_range.value.to,format)}
    fun exportSources(context:Context, format:String="csv")=runExport(context,"sources-report",format){repo.exportSourcesReport(_range.value.from,_range.value.to,format)}
    private fun runExport(context:Context, base:String, format:String, fetch:suspend()->Result<okhttp3.ResponseBody>){viewModelScope.launch{
        when(val r=fetch()){
            is Result.Success->{val f=saveExportToDownloads(context,r.data.bytes(),"$base-${_range.value.from}-to-${_range.value.to}",format);_exportMsg.emit(if(f!=null)"$f saved to Downloads" else "Could not save the file")}
            is Result.Error->_exportMsg.emit("Export failed: ${r.message}")
            else->{}
        }
    }}
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportsScreen(onBack:()->Unit, onTimesheetReport:()->Unit={}, onActorReport:(String,String)->Unit={_,_->}, onPartnerReport:(String,String,String)->Unit={_,_,_->}, vm:ReportsViewModel= hiltViewModel()){
    val report by vm.report.collectAsState(); val loading by vm.loading.collectAsState()
    val sources by vm.sources.collectAsState(); val sourcesLoading by vm.sourcesLoading.collectAsState()
    val context=LocalContext.current
    // Revenue (card + its export, /reports/revenue*) needs the "financial_reports" switch; the server 403s without it.
    val repAuthVm:com.ultimatepro.ui.auth.AuthViewModel=hiltViewModel()
    val repPerms by repAuthVm.permissions.collectAsState()
    val canRevenue=com.ultimatepro.domain.model.canDo(repPerms,"financial_reports")
    // Earnings export (/reports/earnings/export) needs accounting View; sources export needs "See source rates".
    val canEarningsExport=com.ultimatepro.domain.model.canPermission(repPerms,"accounting_earnings","view")
    val canSourcesExport=com.ultimatepro.domain.model.canDo(repPerms,"see_source_rates")
    val snackbarState=remember{SnackbarHostState()}
    LaunchedEffect(Unit){vm.exportMsg.collect{msg->snackbarState.showSnackbar(msg)}}
    Scaffold(
        snackbarHost={SnackbarHost(snackbarState)},
        topBar={Column{TopAppBar(title={Text("Reports",fontWeight=FontWeight.Bold)},navigationIcon={IconButton(onClick=onBack){Icon(Icons.Default.ArrowBack,null)}},actions={IconButton(onClick={vm.load();vm.loadSources();vm.loadPeriod()}){Icon(androidx.compose.ui.res.painterResource(com.ultimatepro.R.drawable.up_refresh),null)}});ShineHairline()}}
    ){padding->
        if(loading){LoadingView();return@Scaffold}
        val r=report
        val range by vm.range.collectAsState()
        val revenue by vm.revenue.collectAsState(); val techRows by vm.techRows.collectAsState(); val partners by vm.partners.collectAsState()
        var pickFrom by remember{mutableStateOf(false)}; var pickTo by remember{mutableStateOf(false)}
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)){
            // QA#94: period chips (web Reports); scope Sources + all CSV exports
            androidx.compose.foundation.lazy.LazyRow(Modifier.testTag("report-chips"),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                items(REPORT_CHIPS.size){i-> val (id,label)=REPORT_CHIPS[i]
                    FilterChip(selected=range.id==id,onClick={vm.setRange(id)},label={Text(label)},
                        colors=FilterChipDefaults.filterChipColors(selectedContainerColor=AppColors.Blue,selectedLabelColor=androidx.compose.ui.graphics.Color.White))
                }
            }
            if(range.id=="custom") Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                AppButton(onClick={pickFrom=true},label=com.ultimatepro.util.formatDateOnly(range.from),modifier=Modifier.weight(1f),leadingIcon=Icons.Default.CalendarToday)
                AppButton(onClick={pickTo=true},label=com.ultimatepro.util.formatDateOnly(range.to),modifier=Modifier.weight(1f),leadingIcon=Icons.Default.CalendarToday)
            }
            Text("Period: ${com.ultimatepro.util.formatDateOnly(range.from)} to ${com.ultimatepro.util.formatDateOnly(range.to)}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(pickFrom||pickTo){
                val ps=rememberMondayDatePickerState()
                DatePickerDialog(onDismissRequest={pickFrom=false;pickTo=false},
                    confirmButton={AppButton(onClick={ps.selectedDateMillis?.let{ms->val d=java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString(); if(pickFrom) vm.setRange("custom",from=d) else vm.setRange("custom",to=d)};pickFrom=false;pickTo=false},label="OK")},
                    dismissButton={AppButton(onClick={pickFrom=false;pickTo=false},label="Cancel")}){MondayDatePicker(state=ps)}
            }
            // Timesheet Report shortcut
            Card(Modifier.fillMaxWidth().clickable{onTimesheetReport()},shape=androidx.compose.foundation.shape.RoundedCornerShape(14.dp)){
                Row(Modifier.padding(16.dp),verticalAlignment=Alignment.CenterVertically){
                    Icon(Icons.Default.AccessTime,null,tint=AppColors.Blue,modifier=Modifier.size(28.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)){
                        Text("Timesheet Report",fontWeight=FontWeight.SemiBold)
                        Text("Clock-in/out hours by technician",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Default.ChevronRight,null,tint=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if(canRevenue) r?.revenue?.let{rev->
                Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp)){
                    Column(Modifier.padding(16.dp)){
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            Text("Revenue",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                            ExportChoiceButton(onExport={f->vm.exportRevenue(context,f)},iconOnly=true)
                        }
                        // Web parity: the tiles for the picked period (/reports/revenue rows summed)
                        val rows=revenue.orEmpty()
                        val cash=rows.sumOf{rNum(it["cash"])}; val card=rows.sumOf{rNum(it["card"])}; val online=rows.sumOf{rNum(it["online"])}
                        Spacer(Modifier.height(8.dp))
                        Column(Modifier.testTag("revenue-tiles"),verticalArrangement=Arrangement.spacedBy(8.dp)){
                            listOf(listOf("Total Revenue" to formatMoney(rows.sumOf{rNum(it["total"])}),"Payments" to "${rows.sumOf{rNum(it["payment_count"])}.toInt()}"),
                                   listOf("Cash" to formatMoney(cash),"Card + Online" to formatMoney(card+online))).forEach{pair->
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                    pair.forEach{(l,v)-> Card(Modifier.weight(1f),shape=RoundedCornerShape(10.dp),colors=CardDefaults.cardColors(containerColor=AppColors.Blue.copy(alpha=0.06f))){
                                        Column(Modifier.padding(10.dp)){Text(l.uppercase(),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant);Text(v,fontWeight=FontWeight.Bold,fontSize=18.sp)}
                                    }}
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                            listOf("This Month" to formatMoney(rev.this_month),"Last Month" to formatMoney(rev.last_month),"Today" to formatMoney(rev.today)).forEach{(l,v)->
                                Column(horizontalAlignment=Alignment.CenterHorizontally){Text(v,fontWeight=FontWeight.Bold,color=AppColors.Blue);Text(l,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                            }
                        }
                    }
                }
            }
            r?.jobs?.let{jobs->
                Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp)){
                    Column(Modifier.padding(16.dp)){
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            Text("Jobs",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                            ExportChoiceButton(onExport={f->vm.exportJobs(context,f)},iconOnly=true)
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                            listOf("Total" to "${jobs.total}","Completed" to "${jobs.completed}","Cancelled" to "${jobs.cancelled}","Rate" to "${jobs.completion_rate_pct?.let{"%.0f".format(it)}?:"-"}%").forEach{(l,v)->
                                Column(horizontalAlignment=Alignment.CenterHorizontally){Text(v,fontWeight=FontWeight.Bold);Text(l,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                            }
                        }
                    }
                }
            }
            r?.calls?.let{calls->
                Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp)){
                    Column(Modifier.padding(16.dp)){
                        Text("Calls",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                            listOf("Total" to "${calls.total_calls}","Missed" to "${calls.missed}").forEach{(l,v)->
                                Column(horizontalAlignment=Alignment.CenterHorizontally){Text(v,fontWeight=FontWeight.Bold);Text(l,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                            }
                        }
                    }
                }
            }
            if(r?.top_techs?.isNotEmpty()==true){
                Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp)){
                    Column(Modifier.padding(16.dp)){
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            Text("Top Technicians",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                            if(canEarningsExport) ExportChoiceButton(onExport={f->vm.exportEarnings(context,f)},iconOnly=true)
                        }
                        Spacer(Modifier.height(8.dp))
                        r.top_techs?.forEachIndexed{i,t->
                            Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
                                Text("${i+1}.",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.width(20.dp))
                                val c=try{androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(t.color))} catch(e:Exception){AppColors.Blue}
                                AvatarCircle(t.initials,c,30.dp,10.sp)
                                Spacer(Modifier.width(8.dp))
                                Text(t.fullName,fontWeight=FontWeight.Medium,modifier=Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            // David 2026-12-18 (2): "Every technician should have his own report there"
            techRows?.let{rows->
                Card(Modifier.fillMaxWidth().testTag("tech-reports"),shape=RoundedCornerShape(14.dp)){
                    Column(Modifier.padding(16.dp)){
                        Text("Technician reports",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                        Text("Each person's own statement for these dates",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                        if(rows.isEmpty()) Text("No technicians",style=MaterialTheme.typography.bodySmall)
                        rows.forEach{t->
                            Row(Modifier.fillMaxWidth().clickable{onActorReport(if(t.isRoster)"roster" else "tech",t.id)}.padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                                Column(Modifier.weight(1f)){
                                    Text(t.name,fontWeight=FontWeight.Medium)
                                    Text(listOfNotNull(if(t.isRoster)"Roster" else "Team", if(t.workerType=="subcontractor")"1099" else null, "${t.jobs} jobs").joinToString(" · "),
                                        style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Column(horizontalAlignment=Alignment.End){
                                    Text(formatMoney(t.balance),fontWeight=FontWeight.SemiBold,color=if(t.balance>0)AppColors.Green else AppColors.Slate)
                                    Text("balance owed",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Icon(Icons.Default.ChevronRight,null,tint=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
            // Web parity: Partners (each partner's settlement, with its export and send, on the partner report screen)
            if(partners.isNotEmpty()){
                Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp)){
                    Column(Modifier.padding(16.dp)){
                        Text("Partners",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                        partners.forEach{(pid,pname)->
                            Row(Modifier.fillMaxWidth().clickable{onPartnerReport(pid,range.from,range.to)}.padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                                Text(pname,fontWeight=FontWeight.Medium,modifier=Modifier.weight(1f))
                                Text("View report",style=MaterialTheme.typography.labelMedium,color=AppColors.Blue)
                                Icon(Icons.Default.ChevronRight,null,tint=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            // Sources ROI card
            val src = sources
            if (sourcesLoading) {
                Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){CircularProgressIndicator(Modifier.size(24.dp))}
            } else if (src != null && (src.network.isNotEmpty() || src.externalContacts.isNotEmpty() || src.ownCompany.isNotEmpty())) {
                Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp)){
                    Column(Modifier.padding(16.dp)){
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            Text("Job Sources",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                            if(canSourcesExport) ExportChoiceButton(onExport={f->vm.exportSources(context,f)},iconOnly=true)
                        }
                        Spacer(Modifier.height(8.dp))
                        if(src.network.isNotEmpty()){
                            Text("Network Partners",style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.SemiBold,color=AppColors.Green)
                            src.network.forEach{row->SourceRow(row.sourceName,row.jobCount,row.totalRevenue,row.avgTicket)}
                            Spacer(Modifier.height(6.dp))
                        }
                        if(src.externalContacts.isNotEmpty()){
                            Text("Source Contacts",style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.SemiBold,color=AppColors.Blue)
                            src.externalContacts.forEach{row->SourceRow(row.sourceName,row.jobCount,row.totalRevenue,row.avgTicket,row.profitAllocationPct)}
                            Spacer(Modifier.height(6.dp))
                        }
                        if(src.ownCompany.isNotEmpty()){
                            Text("Ad Channels",style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.SemiBold,color=AppColors.Orange)
                            src.ownCompany.forEach{row->SourceRow(row.sourceName,row.jobCount,row.totalRevenue,row.avgTicket)}
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceRow(name:String,jobs:Int,revenue:Double,avg:Double,profitPct:Double?=null){
    Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){
            Text(name,fontWeight=FontWeight.Medium)
            profitPct?.let{if(it>0)Text("${it.toInt()}% allocation",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        }
        Column(horizontalAlignment=Alignment.End){
            Text(formatMoney(revenue),fontWeight=FontWeight.SemiBold,color=AppColors.Blue)
            Text("$jobs jobs · avg ${formatMoney(avg)}",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
