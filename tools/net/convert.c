// stdin: lichess_db_eval jsonl. argv[1]: output of 32-byte records, board seen from the side to move (as "white").
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <ctype.h>
typedef struct { uint64_t occ; uint8_t pc[16]; int16_t score; uint8_t src; uint8_t n; uint32_t rnd; } Rec;
static const char *PC = " PNBRQK  pnbrqk";
typedef struct { uint8_t sq[64]; int stm; int ep; } Pos; // sq a1=0
static int pcode(char c){ const char*p="PNBRQK"; const char*q=strchr(p,toupper(c)); if(!q) return 0; int t=q-p+1; return isupper(c)?t:t|8; }
static int parsefen(const char*s, Pos*p){ memset(p,0,sizeof*p); int r=7,f=0; while(*s&&*s!=' '){ if(*s=='/'){r--;f=0;} else if(isdigit(*s)) f+=*s-'0'; else { int c=pcode(*s); if(!c||r<0||f>7) return 0; p->sq[r*8+f++]=c;} s++; } if(*s!=' ')return 0; s++; p->stm=*s=='b'; p->ep=-1; s+=2; while(*s&&*s!=' ')s++; if(*s==' '){s++; if(*s>='a'&&*s<='h') p->ep=(s[1]-'1')*8+s[0]-'a';} return 1; }
static int attacked(const Pos*p,int k,int by){ int kf=k&7,kr=k>>3; 
  int pr=by==0?kr-1:kr+1; for(int d=-1;d<=1;d+=2){int f=kf+d; if(f>=0&&f<8&&pr>=0&&pr<8&&p->sq[pr*8+f]==(1|by<<3)) return 1;}
  static const int N[8][2]={{1,2},{2,1},{-1,2},{-2,1},{1,-2},{2,-1},{-1,-2},{-2,-1}};
  for(int i=0;i<8;i++){int f=kf+N[i][0],r=kr+N[i][1]; if(f>=0&&f<8&&r>=0&&r<8&&p->sq[r*8+f]==(2|by<<3))return 1;}
  for(int dr=-1;dr<=1;dr++)for(int df=-1;df<=1;df++){ if(!dr&&!df)continue; int f=kf+df,r=kr+dr,n=0; while(f>=0&&f<8&&r>=0&&r<8){int q=p->sq[r*8+f]; n++; if(q){ if((q>>3)==by){int t=q&7; if(t==5||(t==6&&n==1)||(t==4&&(!dr||!df))||(t==3&&dr&&df))return 1;} break;} f+=df;r+=dr;} }
  return 0; }
static int king(const Pos*p,int c){ for(int i=0;i<64;i++) if(p->sq[i]==(6|c<<3)) return i; return -1; }
static int mvparse(const char*s,int*fr,int*to,int*pr){ if(s[0]<'a'||s[0]>'h'||s[2]<'a'||s[2]>'h')return 0; *fr=(s[1]-'1')*8+s[0]-'a'; *to=(s[3]-'1')*8+s[2]-'a'; *pr=0; if(s[4]&&strchr("nbrq",s[4])) *pr=pcode(toupper(s[4])); return *fr>=0&&*fr<64&&*to>=0&&*to<64; }
static int noisy(const Pos*p,int fr,int to,int pr){ if(pr) return 1; int q=p->sq[to]; if(q&&(q>>3)!=p->stm) return 1; if((p->sq[fr]&7)==1&&to==p->ep) return 1; return 0; }
static void apply(Pos*p,int fr,int to,int pr){ int m=p->sq[fr],c=m>>3; int ep=-1; if((m&7)==6&&p->sq[to]==(4|c<<3)){ int r=fr&56; p->sq[fr]=0;p->sq[to]=0; if((to&7)>(fr&7)){p->sq[r+6]=m;p->sq[r+5]=4|c<<3;}else{p->sq[r+2]=m;p->sq[r+3]=4|c<<3;} }
  else { if((m&7)==1&&to==p->ep) p->sq[(fr&56)|(to&7)]=0; if((m&7)==6&&abs((to&7)-(fr&7))==2){int r=fr&56; if((to&7)==6){p->sq[r+7]=0;p->sq[r+5]=4|c<<3;}else{p->sq[r]=0;p->sq[r+3]=4|c<<3;}} p->sq[to]=pr?(pr|c<<3):m; p->sq[fr]=0; if((m&7)==1&&abs(to-fr)==16) ep=(to+fr)/2; }
  p->ep=ep; p->stm^=1; }
static FILE*o; static uint64_t seed=88172645463325252ULL; static uint64_t rn(){seed^=seed<<13;seed^=seed>>7;seed^=seed<<17;return seed;}
static long out[4];
static void emit(const Pos*p,int wscore,int src){ Rec r; memset(&r,0,sizeof r); int n=0; for(int i=0;i<64;i++){ int q=p->stm?p->sq[i^56]:p->sq[i]; if(!q)continue; if(p->stm) q^=8; if(n>=32)return; r.occ|=1ULL<<i; r.pc[n>>1]|=q<<((n&1)*4); n++; } r.n=n; int s=p->stm?-wscore:wscore; if(s>4000)s=4000; if(s<-4000)s=-4000; r.score=s; r.src=src; r.rnd=rn()>>32; fwrite(&r,32,1,o); out[src]++; }
static int material(const Pos*p){ static const int V[8]={0,1,3,3,5,9,0,0}; int m=0; for(int i=0;i<64;i++){int q=p->sq[i]; m+=(q>>3)?-V[q&7]:V[q&7];} return m; }

typedef struct { char line[96]; int depth,kn,cp,mate,hm; } Row;
static Row R[256]; static int nr; static long fens;
static void flushfen(const char*fen){ if(!nr)return; fens++; Pos p; if(!parsefen(fen,&p)||king(&p,0)<0||king(&p,1)<0){nr=0;return;} int bd=-1,kn=0; for(int i=0;i<nr;i++) if(R[i].depth>bd){bd=R[i].depth;kn=R[i].kn;} if(bd<14){nr=0;return;}
 int chk=attacked(&p,king(&p,p.stm),p.stm^1); int mat=material(&p); int idx=0;
 for(int i=0;i<nr;i++){ if(R[i].depth!=bd||R[i].kn!=kn)continue; int sc=R[i].cp; if(R[i].hm){int k=R[i].mate; if(k==0){idx++;continue;} sc=k>0?2500:-2500; if(k>0?mat<3:mat>-3){idx++;continue;}}
  char*mv=R[i].line; int f,t,pr; if(!mvparse(mv,&f,&t,&pr))break; if((p.sq[f]==0)||((p.sq[f]>>3)!=p.stm))break;
  if(idx==0&&!chk&&!noisy(&p,f,t,pr)) emit(&p,sc,0);
  Pos q=p; char*sp=mv; int ply=0; int want2=idx==0?(rn()&1?4+(rn()&1):-1):-1; int want1=idx>0||(rn()&3)==0;
  while(1){ while(*sp&&*sp!=' ')sp++; if(*sp!=' ')break; sp++; apply(&q,f,t,pr); ply++; if(!mvparse(sp,&f,&t,&pr))break; if((q.sq[f]==0)||((q.sq[f]>>3)!=q.stm))break;
   if(((ply==1&&want1)||ply==want2)&&!attacked(&q,king(&q,q.stm),q.stm^1)&&!noisy(&q,f,t,pr)) emit(&q,sc,ply>1?3:(idx>0?2:1)); if(ply>=want2)break; }
  if(++idx>=5)break; }
 nr=0; }
int main(int a,char**v){ o=fopen(v[1],"wb"); setvbuf(o,0,_IOFBF,1<<22); char*l=0;size_t cap=0; char cur[128]=""; long n=0; ssize_t len;
 while((len=getline(&l,&cap,stdin))>0){ if(l[len-1]=='\n')l[--len]=0; n++; char*f[6];int k=0;char*s=l; f[k++]=s; while(*s&&k<6){ if(*s=='|'){*s=0;f[k++]=s+1;} s++; } if(k<6||strlen(f[0])>120)continue;
  if(strcmp(cur,f[0])){ flushfen(cur); strcpy(cur,f[0]); }
  if(nr<256){ Row*r=&R[nr++]; strncpy(r->line,f[1],95); r->line[95]=0; r->depth=atoi(f[2]); r->kn=atoi(f[3]); r->hm=f[5][0]!=0; r->cp=atoi(f[4]); r->mate=atoi(f[5]); }
  if(n%10000000==0){fprintf(stderr,"%ld rows %ld fens out %ld %ld %ld %ld\n",n,fens,out[0],out[1],out[2],out[3]);} }
 flushfen(cur); fclose(o); fprintf(stderr,"done %ld rows %ld fens out %ld %ld %ld %ld\n",n,fens,out[0],out[1],out[2],out[3]); return 0; }
