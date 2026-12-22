// Tiny NNUE trainer: (KB king buckets x 768, mirrored) -> H x2 (SCReLU) -> 1, OB output buckets by piece count.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <math.h>
#include <pthread.h>
#include <time.h>
#ifndef H
#define H 32
#endif
#ifndef KB
#define KB 1
#endif
#define OB 8
#ifndef S
#define S 300.0f
#endif
#define FT (768*(KB>1?KB+1:1))
typedef struct { uint64_t occ; uint8_t pc[16]; int16_t score; uint8_t src; uint8_t n; uint32_t rnd; } Rec;
typedef struct { float W[FT][H]; float B[H]; float O[OB][2*H]; float OBias[OB]; } Net;
#define NP (sizeof(Net)/sizeof(float))
static Net net, m1, m2; 
typedef struct { Net g; double loss; long n; uint8_t used[FT]; } Work;
static Work *wk[2];
static Rec *D; static long N, NV;
// king bucket by (mirrored file 0..3, rank)
static int kbucket(int f,int r){
#if KB==1
 return 0;
#elif KB==2
 return r<=1?0:1;
#elif KB==3
 return r<=1?(f<=2?0:1):2;
#else
 return r==0?(f<=1?0:(f==2?1:1)):(r==1?2:3);
#endif
}
static inline int feats(const Rec*r,int*fs,int*fn){ int n=0; uint64_t o=r->occ; int sq[32],pc[32]; int ks=0,kn=0; while(o){int s=__builtin_ctzll(o);o&=o-1;int p=(r->pc[n>>1]>>((n&1)*4))&15; sq[n]=s;pc[n]=p; if(p==6)ks=s; else if(p==14)kn=s^56; n++;}
 int ms=(ks&7)>3?7:0, mn=(kn&7)>3?7:0; int bs=kbucket((ks^ms)&7,ks>>3), bn=kbucket((kn^mn)&7,kn>>3);
 int os=KB>1?768*(1+bs):0, on=KB>1?768*(1+bn):0;
 for(int i=0;i<n;i++){ int t=(pc[i]&7)-1,c=pc[i]>>3; fs[i]=os+(c*6+t)*64+(sq[i]^ms); fn[i]=on+((c^1)*6+t)*64+(sq[i]^56^mn); }
 return n; }
static float fwd(const Rec*r,Work*w){ int fs[32],fn[32]; int n=feats(r,fs,fn); float a[2*H] __attribute__((aligned(32))); 
 for(int i=0;i<H;i++){a[i]=net.B[i];a[H+i]=net.B[i];}
 for(int k=0;k<n;k++){ const float*x=net.W[fs[k]],*y=net.W[fn[k]]; for(int i=0;i<H;i++)a[i]+=x[i]; for(int i=0;i<H;i++)a[H+i]+=y[i];
#if KB>1
  x=net.W[fs[k]%768];y=net.W[fn[k]%768]; for(int i=0;i<H;i++)a[i]+=x[i]; for(int i=0;i<H;i++)a[H+i]+=y[i];
#endif
 }
 int ob=(n-1)/4; if(ob>7)ob=7; const float*O=net.O[ob]; float y=net.OBias[ob]; float c[2*H];
 for(int i=0;i<2*H;i++){ float v=a[i]; v=v<0?0:v>1?1:v; c[i]=v; y+=v*v*O[i]; }
 float sc=r->score; float t=1/(1+expf(-sc/S)); float p=1/(1+expf(-y)); float e=p-t; 
 if(!w) return e*e;
 float g=2*e*p*(1-p); w->g.OBias[ob]+=g; float d[2*H]; float*GO=w->g.O[ob];
 for(int i=0;i<2*H;i++){ GO[i]+=g*c[i]*c[i]; d[i]=(a[i]>0&&a[i]<1)?g*2*c[i]*O[i]:0; }
 for(int i=0;i<H;i++) w->g.B[i]+=d[i]+d[H+i];
 for(int k=0;k<n;k++){ float*x=w->g.W[fs[k]],*z=w->g.W[fn[k]]; w->used[fs[k]]=w->used[fn[k]]=1; for(int i=0;i<H;i++)x[i]+=d[i]; for(int i=0;i<H;i++)z[i]+=d[H+i];
#if KB>1
  x=w->g.W[fs[k]%768];z=w->g.W[fn[k]%768]; for(int i=0;i<H;i++)x[i]+=d[i]; for(int i=0;i<H;i++)z[i]+=d[H+i];
#endif
 }
 return e*e; }
static long bs0; static int BS=16384; static int valmode; static pthread_barrier_t b1,b2; static int quit;
static void run(int id){ Work*w=wk[id]; w->loss=0; long a=bs0+(long)BS*id/2,b=bs0+(long)BS*(id+1)/2; if(!valmode) memset(&w->g,0,sizeof(Net)); for(long i=a;i<b;i++) w->loss+=fwd(&D[i],valmode?0:w); }
static void*thr(void*x){ for(;;){pthread_barrier_wait(&b1); if(quit)return 0; run(1); pthread_barrier_wait(&b2);} }
static double step2(){ pthread_barrier_wait(&b1); run(0); pthread_barrier_wait(&b2); return wk[0]->loss+wk[1]->loss; }
static double val(){ valmode=1; double l=0; long c=0; for(long i=N;i+BS<=N+NV;i+=BS){bs0=i;l+=step2();c+=BS;} valmode=0; return l/c; }
static uint64_t sd=1234567891234567ULL; static uint64_t rn(){sd^=sd<<13;sd^=sd>>7;sd^=sd<<17;return sd;}
int main(int c,char**v){ // data out epochs lr [init] [maxrec]
 FILE*f=fopen(v[1],"rb"); fseek(f,0,SEEK_END); long tot=ftell(f)/32; if(c>6&&atol(v[6])<tot)tot=atol(v[6]); rewind(f); D=malloc(tot*32); tot=fread(D,32,tot,f); fclose(f);
 NV=65536*8; if(NV>tot/10)NV=tot/10/16384*16384; N=tot-NV; for(long i=N-1;i>0;i--){long j=rn()%(i+1);Rec t=D[i];D[i]=D[j];D[j]=t;}
 int ep=atoi(v[3]); float lr0=atof(v[4]); for(size_t i=0;i<FT;i++)for(int j=0;j<H;j++)net.W[i][j]=(KB>1&&i>=768)?0:((rn()%20001)/10000.0f-1)*0.1f; for(int j=0;j<H;j++)net.B[j]=0.3f; for(int b=0;b<OB;b++)for(int j=0;j<2*H;j++){ if(b==0) net.O[b][j]=((rn()%20001)/10000.0f-1)*0.3f; else net.O[b][j]=net.O[0][j]; }
 if(c>5&&v[5][0]!='-'){f=fopen(v[5],"rb");fread(&net,sizeof net,1,f);fclose(f);}
 wk[0]=aligned_alloc(64,(sizeof(Work)+63)/64*64);wk[1]=aligned_alloc(64,(sizeof(Work)+63)/64*64); pthread_barrier_init(&b1,0,2);pthread_barrier_init(&b2,0,2); pthread_t t; pthread_create(&t,0,thr,0);
 long steps=N/BS; long T=steps*ep,st=0; float*P=(float*)&net,*M=(float*)&m1,*V=(float*)&m2; time_t t0=time(0); fprintf(stderr,"N %ld NV %ld val0 %.6f\n",N,NV,val()); double p1=1,p2=1;
 for(int e=0;e<ep;e++){ double L=0; for(long s=0;s<steps;s++){ bs0=s*BS; L+=step2(); st++; float lr=lr0*(0.5f*(1+cosf(M_PI*st/T))*0.99f+0.01f); if(st<500)lr*=st/500.0f; p1*=0.9;p2*=0.999; float c1=1/(1-p1),c2=1/(1-p2); float*g=(float*)&wk[0]->g,*h=(float*)&wk[1]->g; float ib=1.0f/BS;
   for(size_t i=0;i<NP;i++){ float x=(g[i]+h[i])*ib; M[i]=0.9f*M[i]+0.1f*x; V[i]=0.999f*V[i]+0.001f*x*x; P[i]-=lr*M[i]*c1/(sqrtf(V[i]*c2)+1e-8f); }
   for(int b=0;b<OB;b++)for(int j=0;j<2*H;j++){float*o=&net.O[b][j]; if(*o>8)*o=8; if(*o<-8)*o=-8;} for(size_t i=0;i<FT*H;i++){ if(P[i]>1.9f)P[i]=1.9f; if(P[i]<-1.9f)P[i]=-1.9f; } }
  fprintf(stderr,"ep %d train %.6f val %.6f %lds\n",e+1,L/(steps*BS),val(),(long)(time(0)-t0)); f=fopen(v[2],"wb");fwrite(&net,sizeof net,1,f);fclose(f); }
 return 0; }
