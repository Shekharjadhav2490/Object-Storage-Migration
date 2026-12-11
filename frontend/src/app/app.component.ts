import { Component, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { forkJoin } from 'rxjs';

interface Dashboard {
  totalJobs: number; draftJobs: number; totalRevisions: number; migrated: number;
  failed: number; pending: number; inProgress: number; other: number; verifiedBytes: number;
  liveMigrationEnabled: boolean;
}
interface JobDraft { name: string; fromDate: string; toDate: string; sourceRule: string; targetRule: string; }
interface Job extends JobDraft { id: string; status: string; createdAt: string; }

@Component({
  selector:'app-root', standalone:true, imports:[CommonModule, FormsModule],
  templateUrl:'./app.component.html'
})
export class AppComponent implements OnInit {
  private http=inject(HttpClient);
  dashboard: Dashboard | null=null;
  jobs: Job[]=[];
  form: JobDraft={name:'',fromDate:'',toDate:'',sourceRule:'',targetRule:''};
  loading=false; saving=false; error=''; message='';
  ngOnInit(){ this.refresh(); }
  get validRange(){ return !this.form.fromDate || !this.form.toDate || this.form.fromDate<=this.form.toDate; }
  get verifiedGb(){ return (this.dashboard?.verifiedBytes ?? 0)/1e9; }
  get progress(){ return this.dashboard?.totalRevisions ? this.dashboard.migrated/this.dashboard.totalRevisions*100 : 0; }
  refresh(){
    this.loading=true; this.error='';
    forkJoin({dashboard:this.http.get<Dashboard>('/api/v1/dashboard'),jobs:this.http.get<Job[]>('/api/v1/jobs')})
      .subscribe({next:r=>{this.dashboard=r.dashboard;this.jobs=r.jobs;this.loading=false;},
        error:e=>{this.loading=false;this.error=this.errorText(e);}});
  }
  create(){
    if(this.saving || !this.validRange) return;
    this.saving=true; this.error=''; this.message='';
    this.http.post<Job>('/api/v1/jobs',this.form).subscribe({
      next:()=>{this.saving=false;this.message='Draft saved. No content migration has been started.';this.form.name='';this.refresh();},
      error:e=>{this.saving=false;this.error=this.errorText(e);}
    });
  }
  private errorText(e:HttpErrorResponse):string {
    return typeof e.error?.message==='string' ? e.error.message : 'Request failed. Check the local backend and database.';
  }
}
