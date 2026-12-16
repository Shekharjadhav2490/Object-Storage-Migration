import { Component, OnInit, OnDestroy, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpClient, HttpErrorResponse, HttpHeaders, HttpParams } from '@angular/common/http';
import { forkJoin, interval, Subscription } from 'rxjs';

type Period = 'DAILY' | 'WEEKLY' | 'MONTHLY';
interface HistoryBucket {start:string;verifiedRevisions:number;verifiedPrimaryBytes:number;}
interface RepositoryHistory {timeZone:string;buckets:HistoryBucket[];}
interface RepositoryRate extends Rate {remainingRevisions:number;revisionsPerHour:number;}
interface BatchRange {fromDate:string;toDate:string;}
interface Portfolio {discoveredRevisions:number;verifiedRevisions:number;verifiedPrimaryBytes:number;unresolvedRevisions:number;}
interface Dashboard {
  totalJobs:number; draftJobs:number; totalRevisions:number; migrated:number; failed:number;
  pending:number; inProgress:number; other:number; verifiedBytes:number; liveMigrationEnabled:boolean;
}
interface Settings {mode:string;liveMigrationEnabled:boolean;workers:number;maxRevisions:number;retrySeconds:number;windowStartUtc:string;windowEndUtc:string;windowOpen:boolean;maxChecksumBytes:number;}
interface JobDraft {name:string;fromDate:string;toDate:string;sourceRule:string;targetRule:string;}
interface Job extends JobDraft {id:string;status:string;createdAt:string;}
interface Summary {uniqueContentIds:number;logicalBytes:number;verifiedBytes:number;states:Record<string,number>;}
interface Item {id:number;did:number;contentId:string;revision:string;contentDate:string;sourceRule:string;targetRule:string;bytes:number;status:string;httpStatus:number|null;errorCode:string|null;errorMessage:string|null;attempts:number;}
interface Page {total:number;offset:number;limit:number;items:Item[];}
interface Attempt {attempt:number;startedAt:string;endedAt:string|null;httpStatus:number|null;errorCode:string|null;errorMessage:string|null;}
interface Integrity {sourceSha256:string;destinationSha256:string|null;sourceBytes:number;destinationBytes:number|null;sourceReadAt:string;destinationReadAt:string|null;match:boolean;}
interface Rendition {rendition:string;sourceSha256:string;destinationSha256:string|null;sourceBytes:number;destinationBytes:number|null;checkedAt:string|null;match:boolean;}
interface WorkerDetail {name:string;busy:boolean;settled:number;averageMillis:number;}
interface Workers {capacity:number;dispatchLimit:number;active:number;available:number;settledTasks:number;requestsPerSecond:number;heapUsedBytes:number;heapMaxBytes:number;}
interface Session {role:string;actor:string;notificationsEnabled:boolean;}
interface Rate {verifiedLastHour:number;bytesLastHour:number;remainingBytes:number;mbPerSecond:number;estimatedHours:number|null;}
interface Notice {eventId:number;eventType:string;status:string;createdAt:string;sentAt:string|null;errorCode:string|null;}
interface Audit {actor:string;role:string;action:string;httpStatus:number|null;createdAt:string;}
interface JobEvent {type:string;detail:string;createdAt:string;}

@Component({selector:'app-root',standalone:true,imports:[CommonModule,FormsModule],templateUrl:'./app.component.html'})
export class AppComponent implements OnInit,OnDestroy {
  databaseForm={type:'H2',url:'',username:'',password:''};
  databaseResult=''; databaseTesting=false;
  testDatabase(){
    if(this.databaseTesting||this.session?.role!=='ADMIN')return;
    this.databaseTesting=true;this.databaseResult='';
    const payload={...this.databaseForm};this.databaseForm.password='';
    this.http.post<{status:string;product:string;elapsedMillis:number}>(this.api('/api/v1/admin/database/test'),payload,this.options()).subscribe({
      next:r=>{this.databaseTesting=false;this.databaseResult=r.status+' · '+r.product+' · '+r.elapsedMillis+' ms';},
      error:e=>{this.databaseTesting=false;this.databaseResult=this.errorText(e);}
    });
  }
  view='dashboard';
  readonly views=[{id:'dashboard',label:'Dashboard'},{id:'planning',label:'Create Migration Job'},{id:'status',label:'Migration Status'},{id:'settings',label:'Application settings'},{id:'database',label:'Database settings'},{id:'connection',label:'WCC connection'},{id:'errors',label:'Content and errors'},{id:'workers',label:'Thread management'},{id:'reports',label:'Reports and audit'}];
  username='';
  private loginUser='';
  signOut(){window.location.reload();}
  readonly environments=['DEV','TEST','UAT','PROD'];
  environmentInfo:{name:string;mode:string;liveMigrationEnabled:boolean;workers:number;requestsPerSecond:number;tierRules:Record<string,string>;locked:boolean;adminWorkflow:boolean}|null=null;
  connectionResult='';connectionTesting=false;
  testWcc(){if(this.session?.role!=='ADMIN'||this.connectionTesting)return;this.connectionTesting=true;this.connectionResult='';this.http.post<{status:string;environment:string;elapsedMillis:number}>(this.api('/api/v1/environment/test'),{},this.options()).subscribe({next:r=>{this.connectionTesting=false;this.connectionResult=r.environment+' · '+r.status+' · '+r.elapsedMillis+' ms';},error:e=>{this.connectionTesting=false;this.connectionResult='Connection test failed: '+this.errorText(e);}});}
  readonly storageTiers=["Standard","InfrequentAccess","Archive"];
  selectedTier="";
  sourceRuleSetting="";
  readonly unselectedTarget="__MIG_TIER_PENDING__";
  previewId="";
  tierAvailable(tier:string){const target=this.environmentInfo?.tierRules[tier];return !!target&&target.toLowerCase()!==this.sourceRule.toLowerCase();}
  tierLabel(tier:string){return tier==="InfrequentAccess"?"Infrequent Access":tier;}
  get sourceRule(){return this.sourceRuleSetting.trim()||(this.settings?.mode==="demo"?"FileSystemRule":"");}
  get preview(){return this.selectedId===this.previewId&&this.selected?.targetRule===this.unselectedTarget?this.selected:undefined;}
  get previewMatches(){const p=this.preview;return !!p&&p.name===this.form.name.trim()&&p.fromDate===this.form.fromDate&&p.toDate===this.form.toDate&&p.sourceRule===this.sourceRule;}
  get tierSelectionEnabled(){return this.previewMatches&&this.preview?.status==="READY"&&!this.detailLoading&&!!this.summary&&this.totalSelected>0&&!this.saving;}
  get canStartPreview(){return this.canWrite&&this.tierSelectionEnabled&&this.tierAvailable(this.selectedTier)&&
    (this.settings?.mode==="demo"||this.settings?.liveMigrationEnabled===true)&&this.workers?.active===0;}
  onPlanningChange(){this.selectedTier="";this.form.targetRule="";this.portfolio=null;}
  chooseTier(){this.form.targetRule=this.environmentInfo?.tierRules[this.selectedTier]??"";this.portfolio=null;}
  targetLabel(rule:string){return rule===this.unselectedTarget?"Not selected":rule;}
  continuePreview(j:Job){
    this.form={name:j.name,fromDate:j.fromDate,toDate:j.toDate,sourceRule:j.sourceRule,targetRule:""};
    this.sourceRuleSetting=j.sourceRule;this.selectedTier="";this.previewId=j.id;this.select(j.id);this.view="planning";
  }
  get remainingCount(){const s=this.summary?.states??{};return ["PENDING","RETRY_PENDING","IN_PROGRESS","VERIFYING"].reduce((n,k)=>n+(s[k]??0),0);}
  get errorCount(){const s=this.summary?.states??{};return ["FAILED","VALIDATION_FAILED","RECONCILE_REQUIRED"].reduce((n,k)=>n+(s[k]??0),0);}
  private http=inject(HttpClient);
  openEnvironment(name:string){if(!this.environmentInfo||this.environmentInfo.locked||this.saving||!this.environments.includes(name))return;window.location.assign('/'+name.toLowerCase()+'/');}
  private api(path:string){const prefix=window.location.pathname.match(/^\/(dev|test|uat|prod)(?:\/|$)/)?.[1];return (prefix?'/'+prefix:'')+path;}
  private timer?:Subscription;
  private epoch=0;
  batchDays=7;batchRanges:BatchRange[]=[];portfolio:Portfolio|null=null;targetPrimaryTb=50;
  previewBatches(){this.batchRanges=[];this.http.get<BatchRange[]>(this.api('/api/v1/portfolio/plan'),{...this.options(),params:new HttpParams().set('from',this.form.fromDate).set('to',this.form.toDate).set('days',this.batchDays)}).subscribe({next:r=>this.batchRanges=r,error:e=>this.error=this.errorText(e)});}
  useBatch(r:BatchRange){this.form={...this.form,fromDate:r.fromDate,toDate:r.toDate};this.onPlanningChange();}
  loadPortfolio(){this.portfolio=null;this.http.get<Portfolio>(this.api('/api/v1/portfolio/progress'),{...this.options(),params:new HttpParams().set('source',this.sourceRule).set('target',this.environmentInfo?.tierRules[this.selectedTier]??'')}).subscribe({next:r=>this.portfolio=r,error:e=>this.error=this.errorText(e)});}
  period:Period='DAILY';
  history:RepositoryHistory|null=null;
  repositoryRate:RepositoryRate|null=null;
  private repositoryRequest?:Subscription;
  get chartMax(){return Math.max(1,...(this.history?.buckets.map(b=>b.verifiedRevisions)??[]));}
  loadRepositoryMetrics(){
    this.repositoryRequest?.unsubscribe();
    this.history=null;
    this.repositoryRate=null;
    const options=this.options();
    this.repositoryRequest=forkJoin({
      history:this.http.get<RepositoryHistory>(this.api('/api/v1/portfolio/history'),{...options,params:{period:this.period}}),
      rate:this.http.get<RepositoryRate>(this.api('/api/v1/portfolio/throughput'),options)
    }).subscribe({
      next:r=>{this.history=r.history;this.repositoryRate=r.rate;},
      error:e=>this.error=this.errorText(e)
    });
  }
  workerDetails:WorkerDetail[]=[];
  workers:Workers|null=null;workerLimit=1;
  setWorkerLimit(){this.http.post<Workers>(this.api('/api/v1/workers/limit?value=')+encodeURIComponent(this.workerLimit),null,this.options()).subscribe({next:r=>this.workers=r,error:e=>this.error=this.errorText(e)});}
  session:Session|null=null;rate:Rate|null=null;notices:Notice[]=[];audit:Audit[]=[];showAudit=false;
  dashboard:Dashboard|null=null; settings:Settings|null=null; jobs:Job[]=[];
  form:JobDraft={name:'',fromDate:'',toDate:'',sourceRule:'',targetRule:''};
  keyInput=''; private operatorKey='';
  loading=false; detailLoading=false; saving=false; error='';message='';
  selectedId='';summary:Summary|null=null;page:Page|null=null;events:JobEvent[]=[];
  filter='';offset=0;limit=50;selectedItem:Item|null=null;attempts:Attempt[]=[];integrity:Integrity|null=null;renditions:Rendition[]=[];
  readonly statuses=['PENDING','IN_PROGRESS','VERIFYING','SUCCESS','FAILED','RETRY_PENDING','SKIPPED','RECONCILE_REQUIRED','VALIDATION_FAILED','CANCELLED'];
  readonly actions=[{id:'start',label:'Start',states:['READY']},{id:'pause',label:'Pause',states:['RUNNING']},
    {id:'resume',label:'Resume',states:['PAUSED']},{id:'retry',label:'Prepare failed retry',states:['PAUSED','COMPLETED_WITH_ERRORS']},
    {id:'cancel',label:'Cancel unstarted',states:['DRAFT','READY','PAUSED','FAILED']}];
  ngOnInit(){this.refresh();this.timer=interval(5000).subscribe(()=>{if(!this.loading&&!this.saving)this.refresh(true);});}
  ngOnDestroy(){this.timer?.unsubscribe();this.repositoryRequest?.unsubscribe();}
  get canWrite(){return this.session!==null&&this.session.role!=='VIEWER';}
  get validRange(){return !this.form.fromDate||!this.form.toDate||this.form.fromDate<=this.form.toDate;}
  get selected(){return this.jobs.find(j=>j.id===this.selectedId);}
  get verifiedGb(){return (this.dashboard?.verifiedBytes??0)/1e9;}
  get progress(){return this.dashboard?.totalRevisions?100*this.dashboard.migrated/this.dashboard.totalRevisions:0;}
  get totalSelected(){return Object.values(this.summary?.states??{}).reduce((a,b)=>a+b,0);}
  get selectedProgress(){return this.totalSelected?100*(this.summary?.states['SUCCESS']??0)/this.totalSelected:0;}
  private options(){return {headers:new HttpHeaders(this.operatorKey?{'X-Migration-Operator-Key':this.operatorKey,'X-Migration-Admin-User':this.loginUser}:{})};}
  connect(){this.repositoryRequest?.unsubscribe();this.history=null;this.repositoryRate=null;this.loginUser=this.username;this.operatorKey=this.keyInput;this.keyInput='';this.dashboard=null;this.portfolio=null;this.batchRanges=[];this.settings=null;this.environmentInfo=null;this.previewId='';this.selectedTier='';this.sourceRuleSetting='';this.session=null;this.workers=null;this.rate=null;this.notices=[];this.audit=[];this.showAudit=false;this.jobs=[];this.selectedId='';this.summary=null;this.page=null;this.events=[];this.selectedItem=null;this.epoch++;this.refresh();}
  refresh(quiet=false){
    if(this.loading)return;this.loading=true;if(!quiet)this.error='';
    forkJoin({environment:this.http.get<NonNullable<AppComponent["environmentInfo"]>>(this.api('/api/v1/environment'),this.options()),dashboard:this.http.get<Dashboard>(this.api('/api/v1/dashboard'),this.options()),jobs:this.http.get<Job[]>(this.api('/api/v1/jobs'),this.options()),
      settings:this.http.get<Settings>(this.api('/api/v1/settings'),this.options()),session:this.http.get<Session>(this.api('/api/v1/session'),this.options()),workers:this.http.get<Workers>(this.api('/api/v1/workers'),this.options()),workerDetails:this.http.get<WorkerDetail[]>(this.api('/api/v1/workers/details'),this.options())}).subscribe({
      next:r=>{this.environmentInfo=r.environment;this.dashboard=r.dashboard;this.jobs=r.jobs;this.settings=r.settings;this.session=r.session;if(!this.workers)this.workerLimit=r.workers.dispatchLimit;this.workers=r.workers;this.workerDetails=r.workerDetails;this.loading=false;if(this.selectedId)this.loadDetails();},
      error:e=>{this.loading=false;this.error=this.errorText(e);}
    });
  }
  create(){
    if(this.saving||!this.validRange||!this.form.name.trim()||!this.form.fromDate||!this.form.toDate||!this.canWrite||!this.sourceRule||this.environmentInfo?.locked)return;
    this.selectedTier='';this.form.targetRule='';this.portfolio=null;
    if(this.previewMatches&&this.preview&&['DRAFT','FAILED','READY'].includes(this.preview.status)){
      this.action('discover');return;
    }
    this.saving=true;this.error='';this.message='';
    const draft={name:this.form.name.trim(),fromDate:this.form.fromDate,toDate:this.form.toDate,sourceRule:this.sourceRule};
    this.http.post<Job>(this.api('/api/v1/jobs/discovery-drafts'),draft,this.options()).subscribe({
      next:j=>{this.saving=false;this.jobs=[j,...this.jobs.filter(x=>x.id!==j.id)];this.previewId=j.id;this.select(j.id);this.view='planning';this.action('discover');},
      error:e=>{this.saving=false;this.error=this.errorText(e);}
    });
  }
  startPreview(){
    if(!this.canStartPreview||!this.preview)return;
    const id=this.preview.id, count=this.totalSelected, tier=this.selectedTier;
    if(!window.confirm('Start '+count+' eligible revisions to '+this.tierLabel(tier)+'? '+(this.settings?.mode==='demo'?'Simulation only.':'Real WCC storage-rule updates will be issued.')))return;
    this.saving=true;this.error='';this.message='';
    this.http.post<void>(this.api('/api/v1/jobs/')+encodeURIComponent(id)+'/start-with-tier',{tier,eligibleCount:count},this.options()).subscribe({
      next:()=>{this.saving=false;this.previewId='';this.view='status';this.message='Migration started. Monitor its progress here.';this.refresh();this.loadDetails();},
      error:e=>{this.saving=false;this.error=this.errorText(e);this.refresh(true);}
    });
  }
  select(id:string){this.view='status';this.selectedId=id;this.rate=null;this.notices=[];this.filter='';this.offset=0;this.selectedItem=null;this.attempts=[];this.summary=null;this.page=null;this.events=[];this.loadDetails();}
  private params(limit=this.limit){return new HttpParams().set('status',this.filter).set('offset',this.offset).set('limit',limit);}
  loadDetails(){
    if(!this.selectedId)return;const id=this.selectedId,epoch=++this.epoch;this.detailLoading=true;
    const base=this.api('/api/v1/jobs/')+encodeURIComponent(id);
    forkJoin({summary:this.http.get<Summary>(base+'/summary',this.options()),page:this.http.get<Page>(base+'/items',{...this.options(),params:this.params()}),
      events:this.http.get<JobEvent[]>(base+'/events',this.options()),rate:this.http.get<Rate>(base+'/metrics',this.options()),notices:this.http.get<Notice[]>(base+'/notifications',this.options())}).subscribe({
      next:r=>{if(epoch!==this.epoch)return;this.summary=r.summary;this.page=r.page;this.events=r.events;this.rate=r.rate;this.notices=r.notices;this.detailLoading=false;},
      error:e=>{if(epoch!==this.epoch)return;this.detailLoading=false;this.error=this.errorText(e);}
    });
  }
  changeFilter(){this.offset=0;this.selectedItem=null;this.attempts=[];this.loadDetails();}
  changePage(delta:number){this.offset=Math.max(0,this.offset+delta*this.limit);this.selectedItem=null;this.attempts=[];this.loadDetails();}
  allowed(a:{id:string;states:string[]}){
    if(!this.canWrite||this.saving||!this.selected||!a.states.includes(this.selected.status))return false;
    if(['start','resume'].includes(a.id)&&this.selected.targetRule===this.unselectedTarget)return false;
    return !['start','resume'].includes(a.id)||this.settings?.mode==='demo'||this.settings?.liveMigrationEnabled===true;
  }
  action(action:string){
    if(!this.selectedId||this.saving||!this.canWrite)return;
    if(['start','resume','cancel'].includes(action)&&!window.confirm(action==='cancel'?'Cancel unstarted entries? Completed and uncertain results are retained.':this.settings?.mode==='wcc'?'Execute real WCC storage-rule updates for this approved manifest?':'Run the simulated migration?'))return;
    const base=this.api('/api/v1/jobs/')+encodeURIComponent(this.selectedId);
    this.post(base+(action==='discover'?'/discover':'/actions/'+action),action==='discover'?'Read-only discovery requested.':action+' requested.');
  }
  private post(url:string,message:string){
    this.saving=true;this.error='';this.message='';
    this.http.post<void>(url,{},this.options()).subscribe({
      next:()=>{this.saving=false;this.message=message;if(url.endsWith('/discover')){this.summary=null;this.jobs=this.jobs.map(j=>j.id===this.selectedId?{...j,status:'DISCOVERING'}:j);}if(url.endsWith('/actions/start'))this.view='status';this.refresh();this.loadDetails();},
      error:e=>{this.saving=false;this.error=this.errorText(e);}
    });
  }
  inspect(item:Item){this.view='errors';
    this.selectedItem=item;this.attempts=[];this.integrity=null;this.renditions=[];
    const id=this.selectedId;
    this.http.get<Integrity|null>(this.api('/api/v1/jobs/')+encodeURIComponent(id)+'/items/'+item.id+'/integrity',this.options()).subscribe({next:r=>{if(this.selectedId===id&&this.selectedItem?.id===item.id)this.integrity=r;},error:e=>this.error=this.errorText(e)});
    this.http.get<Rendition[]>(this.api('/api/v1/jobs/')+encodeURIComponent(id)+'/items/'+item.id+'/renditions',this.options()).subscribe({next:r=>{if(this.selectedId===id&&this.selectedItem?.id===item.id)this.renditions=r;},error:e=>this.error=this.errorText(e)});
    this.http.get<Attempt[]>(this.api('/api/v1/jobs/')+encodeURIComponent(id)+'/items/'+item.id+'/attempts',this.options()).subscribe({
      next:a=>{if(this.selectedId===id&&this.selectedItem?.id===item.id)this.attempts=a;},error:e=>this.error=this.errorText(e)
    });
  }
  reconcile(item:Item){
    if(!this.canWrite)return;
    if(!window.confirm('Run read-only verification? No new migration write will be issued.'))return;
    this.post(this.api('/api/v1/jobs/')+encodeURIComponent(this.selectedId)+'/items/'+item.id+'/reconcile','Reconciliation requested.');
  }
  exportCsv(){
    if(!this.selectedId)return;
    this.http.get(this.api('/api/v1/jobs/')+encodeURIComponent(this.selectedId)+'/report.csv',{...this.options(),params:this.params(),responseType:'blob'}).subscribe({
      next:blob=>{const url=URL.createObjectURL(blob),a=document.createElement('a');a.href=url;a.download='migration-report-'+this.offset+'.csv';a.click();setTimeout(()=>URL.revokeObjectURL(url),1000);},
      error:e=>this.error=this.errorText(e)
    });
  }
  exportExcel(){
    if(!this.selectedId)return;
    this.http.get(this.api('/api/v1/jobs/')+encodeURIComponent(this.selectedId)+'/report.xlsx',{...this.options(),params:new HttpParams().set('status',this.filter),responseType:'blob'}).subscribe({
      next:blob=>{const url=URL.createObjectURL(blob),a=document.createElement('a');a.href=url;a.download='migration-report.xlsx';a.click();setTimeout(()=>URL.revokeObjectURL(url),1000);},
      error:e=>this.error=this.errorText(e)
    });
  }
  loadAudit(){
    if(this.session?.role!=='ADMIN')return;this.showAudit=true;this.view='reports';
    this.http.get<Audit[]>(this.api('/api/v1/admin/audit'),this.options()).subscribe({next:r=>this.audit=r,error:e=>this.error=this.errorText(e)});
  }
  private errorText(e:HttpErrorResponse):string{
    if(e.status===401)return 'Operator key required or invalid. Enter the local operator key to connect.';
    return typeof e.error?.message==='string'?e.error.message:'Request failed. Check the local backend and database. HTTP '+e.status;
  }
}
