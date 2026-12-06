#include <jni.h>
#include <android/log.h>
#include <EGL/egl.h>
#include <GLES3/gl31.h>
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <mutex>
#include <string>
#include <vector>

#define LOG_TAG "SearsherNative"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
constexpr int kGrid=6, kStride=149, kMaxTargets=12;
constexpr float kLimit=0.32f;
constexpr uint32_t kIndexMask=(1u<<20u)-1u, kNone=0xffffffffu;
const char* kShader=R"GLSL(#version 310 es
precision highp float;
precision highp int;
layout(local_size_x=8,local_size_y=8,local_size_z=1) in;
uniform highp sampler2D uY;
uniform highp sampler2D uU;
uniform highp sampler2D uV;
uniform ivec2 uSize;
uniform int uCount;
layout(std430,binding=1) readonly buffer Targets { float td[]; };
layout(std430,binding=2) buffer Results { uint best[]; };

vec3 rgbAt(int x,int y){
 ivec2 p=ivec2(clamp(x,0,uSize.x-1),clamp(y,0,uSize.y-1));
 float yy=texelFetch(uY,p,0).r*255.0-16.0;
 float uu=texelFetch(uU,p,0).r*255.0-128.0;
 float vv=texelFetch(uV,p,0).r*255.0-128.0;
 float lum=max(0.0,yy);
 return clamp(vec3((298.0*lum+409.0*vv)/65280.0,
                   (298.0*lum-100.0*uu-208.0*vv)/65280.0,
                   (298.0*lum+516.0*uu)/65280.0),0.0,1.0);
}
void main(){
 int x=int(gl_GlobalInvocationID.x), y=int(gl_GlobalInvocationID.y);
 int t=int(gl_GlobalInvocationID.z);
 if(t>=uCount || x>=uSize.x || y>=uSize.y) return;
 int b=t*149;
 float cx=td[b], cy=td[b+1], rw=td[b+2], rh=td[b+3], radius=td[b+4];
 int pw=clamp(int(round(rw*float(uSize.x))),2,uSize.x);
 int ph=clamp(int(round(rh*float(uSize.y))),2,uSize.y);
 int ex=clamp(int(round(cx*float(uSize.x-1)))-pw/2,0,uSize.x-pw);
 int ey=clamp(int(round(cy*float(uSize.y-1)))-ph/2,0,uSize.y-ph);
 int rx=radius>=0.99?uSize.x:max(pw/2,int(float(uSize.x)*radius));
 int ry=radius>=0.99?uSize.y:max(ph/2,int(float(uSize.y)*radius));
 int l=radius>=0.99?0:max(0,ex-rx);
 int r=radius>=0.99?uSize.x-pw:min(uSize.x-pw,ex+rx);
 int top=radius>=0.99?0:max(0,ey-ry);
 int bot=radius>=0.99?uSize.y-ph:min(uSize.y-ph,ey+ry);
 if(x<l || x>r || y<top || y>bot) return;
 float err=0.0;
 int si=b+5;
 for(int row=0;row<6;row++){
  int sy=y+int((float(row)+0.5)*float(ph)/6.0);
  for(int col=0;col<6;col++){
   int sx=x+int((float(col)+0.5)*float(pw)/6.0);
   vec3 c=rgbAt(sx,sy);
   float sum=max(0.0001,c.r+c.g+c.b);
   float chroma=(abs(c.r/sum-td[si])+abs(c.g/sum-td[si+1])+abs(c.b/sum-td[si+2]))*0.5;
   float light=abs(sum/3.0-td[si+3]);
   err+=chroma*0.82+light*0.18;
   si+=4;
  }
 }
 err/=36.0;
 // Prefer the last predicted position. Appearance alone is ambiguous on flat/repeating surfaces.
 float dx=float(x-ex)/float(max(1,rx));
 float dy=float(y-ey)/float(max(1,ry));
 float displacement=sqrt(dx*dx+dy*dy);
 float score=err+displacement*0.26;
 if(err<0.24 && score<0.30){
  uint q=uint(clamp(score/0.30,0.0,0.999)*4095.0);
  uint idx=uint(y*uSize.x+x);
  atomicMin(best[t],(q<<20u)|(idx&0x000fffffu));
 }
}
)GLSL";

struct Pixel{uint8_t r,g,b;};
struct State{
 std::mutex lock;
 EGLDisplay display=EGL_NO_DISPLAY;
 EGLContext context=EGL_NO_CONTEXT;
 EGLSurface surface=EGL_NO_SURFACE;
 GLuint program=0, tex[3]={0,0,0}, targetBuffer=0, resultBuffer=0;
 bool gpu=false, gpuActive=false;
 std::string renderer="CPU native";
 int w=0,h=0;
 std::vector<uint8_t> yy,uu,vv;
};
uint8_t clamp8(int x){return static_cast<uint8_t>(std::max(0,std::min(255,x)));}
Pixel toRgb(uint8_t yi,uint8_t ui,uint8_t vi){
 int y=std::max(0,int(yi)-16),u=int(ui)-128,v=int(vi)-128;
 return {clamp8((298*y+409*v+128)>>8),clamp8((298*y-100*u-208*v+128)>>8),clamp8((298*y+516*u+128)>>8)};
}
bool current(State*s){return s&&s->display!=EGL_NO_DISPLAY&&s->context!=EGL_NO_CONTEXT&&eglMakeCurrent(s->display,s->surface,s->surface,s->context)==EGL_TRUE;}
GLuint shaderCompile(const char*src){
 GLuint sh=glCreateShader(GL_COMPUTE_SHADER);glShaderSource(sh,1,&src,nullptr);glCompileShader(sh);
 GLint ok=0;glGetShaderiv(sh,GL_COMPILE_STATUS,&ok);
 if(!ok){GLint n=0;glGetShaderiv(sh,GL_INFO_LOG_LENGTH,&n);std::string log(std::max(1,n),'\0');glGetShaderInfoLog(sh,n,nullptr,log.data());LOGE("Shader: %s",log.c_str());glDeleteShader(sh);return 0;}
 return sh;
}
bool initGpu(State*s){
 s->display=eglGetDisplay(EGL_DEFAULT_DISPLAY);if(s->display==EGL_NO_DISPLAY)return false;
 EGLint ma=0,mi=0;if(!eglInitialize(s->display,&ma,&mi)||!eglBindAPI(EGL_OPENGL_ES_API))return false;
 const EGLint ca[]={EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,EGL_RENDERABLE_TYPE,0x0040,EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_NONE};
 EGLConfig cfg=nullptr;EGLint count=0;if(!eglChooseConfig(s->display,ca,&cfg,1,&count)||count<1)return false;
 const EGLint pa[]={EGL_WIDTH,1,EGL_HEIGHT,1,EGL_NONE};s->surface=eglCreatePbufferSurface(s->display,cfg,pa);if(s->surface==EGL_NO_SURFACE)return false;
 const EGLint xa[]={EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE};s->context=eglCreateContext(s->display,cfg,EGL_NO_CONTEXT,xa);
 if(s->context==EGL_NO_CONTEXT||!current(s))return false;
 const char*version=reinterpret_cast<const char*>(glGetString(GL_VERSION));
 const char*renderer=reinterpret_cast<const char*>(glGetString(GL_RENDERER));if(renderer)s->renderer=renderer;
 int major=0,minor=0;if(version)std::sscanf(version,"OpenGL ES %d.%d",&major,&minor);
 if(major<3||(major==3&&minor<1)){eglMakeCurrent(s->display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);return false;}
 GLuint sh=shaderCompile(kShader);if(!sh){eglMakeCurrent(s->display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);return false;}
 s->program=glCreateProgram();glAttachShader(s->program,sh);glLinkProgram(s->program);glDeleteShader(sh);
 GLint linked=0;glGetProgramiv(s->program,GL_LINK_STATUS,&linked);if(!linked){GLint n=0;glGetProgramiv(s->program,GL_INFO_LOG_LENGTH,&n);std::string log(std::max(1,n),'\0');glGetProgramInfoLog(s->program,n,nullptr,log.data());LOGE("Link: %s",log.c_str());eglMakeCurrent(s->display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);return false;}
 glGenTextures(3,s->tex);for(GLuint id:s->tex){glBindTexture(GL_TEXTURE_2D,id);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);}
 glGenBuffers(1,&s->targetBuffer);glGenBuffers(1,&s->resultBuffer);
 bool ok=glGetError()==GL_NO_ERROR;eglMakeCurrent(s->display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);return ok;
}
bool pack(State*s,const uint8_t*yp,jlong yc,int yo,const uint8_t*up,jlong uc,int uo,const uint8_t*vp,jlong vc,int vo,
 int sw,int sh,int yr,int ys,int ur,int us,int vr,int vs,int rot,bool mirror,int scale){
 if(!yp||!up||!vp||sw<1||sh<1||yr<1||ys<1||ur<1||us<1||vr<1||vs<1)return false;
 bool side=rot==90||rot==270;int dw=side?sh:sw,dh=side?sw:sh;scale=std::max(1,std::min(12,scale));
 s->w=std::max(1,(dw+scale-1)/scale);s->h=std::max(1,(dh+scale-1)/scale);
 size_t n=size_t(s->w)*s->h;s->yy.resize(n);s->uu.resize(n);s->vv.resize(n);
 for(int y=0;y<s->h;y++){int dy=std::min(dh-1,y*scale+scale/2);for(int x=0;x<s->w;x++){
  int dx=std::min(dw-1,x*scale+scale/2);if(mirror)dx=dw-1-dx;
  int rx=dx,ry=dy;
  if(rot==90){rx=dy;ry=sh-1-dx;}else if(rot==180){rx=sw-1-dx;ry=sh-1-dy;}else if(rot==270){rx=sw-1-dy;ry=dx;}
  rx=std::clamp(rx,0,sw-1);ry=std::clamp(ry,0,sh-1);
  jlong yi=jlong(yo)+jlong(ry)*yr+jlong(rx)*ys,ui=jlong(uo)+jlong(ry/2)*ur+jlong(rx/2)*us,vi=jlong(vo)+jlong(ry/2)*vr+jlong(rx/2)*vs;
  if(yi<0||yi>=yc||ui<0||ui>=uc||vi<0||vi>=vc)return false;
  size_t i=size_t(y)*s->w+x;s->yy[i]=yp[yi];s->uu[i]=up[ui];s->vv[i]=vp[vi];
 }}return true;
}
void texUpload(GLuint id,int w,int h,const std::vector<uint8_t>&d){glBindTexture(GL_TEXTURE_2D,id);glTexImage2D(GL_TEXTURE_2D,0,GL_R8,w,h,0,GL_RED,GL_UNSIGNED_BYTE,d.data());}
bool gpuRun(State*s,const jfloat*t,int count,std::vector<uint32_t>&out){
 if(!s->gpu||s->w*s->h>int(kIndexMask)||count<1)return false;
 if(!current(s))return false;
 texUpload(s->tex[0],s->w,s->h,s->yy);texUpload(s->tex[1],s->w,s->h,s->uu);texUpload(s->tex[2],s->w,s->h,s->vv);
 glUseProgram(s->program);
 glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,s->tex[0]);glUniform1i(glGetUniformLocation(s->program,"uY"),0);
 glActiveTexture(GL_TEXTURE1);glBindTexture(GL_TEXTURE_2D,s->tex[1]);glUniform1i(glGetUniformLocation(s->program,"uU"),1);
 glActiveTexture(GL_TEXTURE2);glBindTexture(GL_TEXTURE_2D,s->tex[2]);glUniform1i(glGetUniformLocation(s->program,"uV"),2);
 glUniform2i(glGetUniformLocation(s->program,"uSize"),s->w,s->h);glUniform1i(glGetUniformLocation(s->program,"uCount"),count);
 glBindBuffer(GL_SHADER_STORAGE_BUFFER,s->targetBuffer);glBufferData(GL_SHADER_STORAGE_BUFFER,count*kStride*sizeof(float),t,GL_STREAM_DRAW);glBindBufferBase(GL_SHADER_STORAGE_BUFFER,1,s->targetBuffer);
 std::vector<uint32_t> init(kMaxTargets,kNone);glBindBuffer(GL_SHADER_STORAGE_BUFFER,s->resultBuffer);glBufferData(GL_SHADER_STORAGE_BUFFER,init.size()*sizeof(uint32_t),init.data(),GL_DYNAMIC_READ);glBindBufferBase(GL_SHADER_STORAGE_BUFFER,2,s->resultBuffer);
 glDispatchCompute((s->w+7)/8,(s->h+7)/8,count);glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT|GL_BUFFER_UPDATE_BARRIER_BIT);
 auto*p=static_cast<uint32_t*>(glMapBufferRange(GL_SHADER_STORAGE_BUFFER,0,count*sizeof(uint32_t),GL_MAP_READ_BIT));
 if(!p){glBindBuffer(GL_SHADER_STORAGE_BUFFER,0);eglMakeCurrent(s->display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);return false;}
 out.assign(p,p+count);glUnmapBuffer(GL_SHADER_STORAGE_BUFFER);glBindBuffer(GL_SHADER_STORAGE_BUFFER,0);
 bool ok=glGetError()==GL_NO_ERROR;s->gpuActive=ok;
 eglMakeCurrent(s->display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
 return ok;
}
Pixel pixelAt(const State*s,int x,int y){size_t i=size_t(std::clamp(y,0,s->h-1))*s->w+std::clamp(x,0,s->w-1);return toRgb(s->yy[i],s->uu[i],s->vv[i]);}
float errorAt(const State*s,const jfloat*t,int left,int top,int pw,int ph){
 float total=0;int si=5;for(int row=0;row<6;row++){int y=std::min(s->h-1,top+int((row+0.5f)*ph/6));for(int col=0;col<6;col++){
  int x=std::min(s->w-1,left+int((col+0.5f)*pw/6));Pixel p=pixelAt(s,x,y);float sum=std::max(1,int(p.r)+int(p.g)+int(p.b));
  float chroma=(std::fabs(p.r/sum-t[si])+std::fabs(p.g/sum-t[si+1])+std::fabs(p.b/sum-t[si+2]))*0.5f;
  total+=chroma*0.82f+std::fabs(sum/765.0f-t[si+3])*0.18f;si+=4;
 }}return total/36.0f;
}
uint32_t cpuRun(const State*s,const jfloat*t){
 int pw=std::clamp(int(std::round(t[2]*s->w)),2,s->w),ph=std::clamp(int(std::round(t[3]*s->h)),2,s->h);
 int ex=std::clamp(int(std::round(t[0]*(s->w-1)))-pw/2,0,s->w-pw),ey=std::clamp(int(std::round(t[1]*(s->h-1)))-ph/2,0,s->h-ph);
 float rad=t[4];int rx=rad>=0.99f?s->w:std::max(pw/2,int(s->w*rad)),ry=rad>=0.99f?s->h:std::max(ph/2,int(s->h*rad));
 int l=rad>=0.99f?0:std::max(0,ex-rx),r=rad>=0.99f?s->w-pw:std::min(s->w-pw,ex+rx);
 int top=rad>=0.99f?0:std::max(0,ey-ry),bot=rad>=0.99f?s->h-ph:std::min(s->h-ph,ey+ry);
 int step=s->w*s->h>220000?2:1,bx=ex,by=ey;
 float bestScore=0.30f,bestAppearance=0.24f;
 auto evaluate=[&](int x,int y){
  float appearance=errorAt(s,t,x,y,pw,ph);
  if(appearance>=0.24f)return;
  float dx=float(x-ex)/float(std::max(1,rx));
  float dy=float(y-ey)/float(std::max(1,ry));
  float score=appearance+std::sqrt(dx*dx+dy*dy)*0.26f;
  if(score<bestScore){bestScore=score;bestAppearance=appearance;bx=x;by=y;}
 };
 for(int y=top;y<=bot;y+=step)for(int x=l;x<=r;x+=step)evaluate(x,y);
 if(step>1){for(int y=std::max(top,by-step);y<=std::min(bot,by+step);y++)for(int x=std::max(l,bx-step);x<=std::min(r,bx+step);x++)evaluate(x,y);}
 if(bestAppearance>=0.24f||bestScore>=0.30f)return kNone;
 uint32_t q=uint32_t(std::clamp(bestScore/0.30f,0.0f,0.999f)*4095);
 return (q<<20u)|(uint32_t(by*s->w+bx)&kIndexMask);
}
jfloatArray sample(JNIEnv*env,const State*s,float l,float t,float r,float b){
 if(s->w<1||s->h<1||s->yy.empty())return nullptr;
 int x0=std::clamp(int(l*(s->w-1)),0,s->w-1),y0=std::clamp(int(t*(s->h-1)),0,s->h-1);
 int x1=std::clamp(int(r*(s->w-1)),0,s->w-1),y1=std::clamp(int(b*(s->h-1)),0,s->h-1);if(x1-x0<2||y1-y0<2)return nullptr;
 std::array<float,147> out{};int rt=0,gt=0,bt=0,si=3,cells=0;
 for(int row=0;row<6;row++)for(int col=0;col<6;col++){
  int cx=x0+int(((col+0.5f)/6)*(x1-x0)),cy=y0+int(((row+0.5f)/6)*(y1-y0));int rr=0,gg=0,bb=0;
  for(int oy=0;oy<2;oy++)for(int ox=0;ox<2;ox++){Pixel p=pixelAt(s,std::min(x1,cx+ox),std::min(y1,cy+oy));rr+=p.r;gg+=p.g;bb+=p.b;}
  rr/=4;gg/=4;bb/=4;rt+=rr;gt+=gg;bt+=bb;cells++;float sum=std::max(1,rr+gg+bb);
  out[si++]=rr/sum;out[si++]=gg/sum;out[si++]=bb/sum;out[si++]=(rr+gg+bb)/765.0f;
 }
 out[0]=rt/cells;out[1]=gt/cells;out[2]=bt/cells;jfloatArray a=env->NewFloatArray(147);env->SetFloatArrayRegion(a,0,147,out.data());return a;
}
}

extern "C" JNIEXPORT jlong JNICALL Java_com_efwiz_searsher_tracking_NativeTracker_nativeCreate(JNIEnv*,jobject){auto*s=new State();s->gpu=initGpu(s);if(!s->gpu)s->renderer="CPU native · OpenGL ES 3.1 недоступен";return reinterpret_cast<jlong>(s);}
extern "C" JNIEXPORT void JNICALL Java_com_efwiz_searsher_tracking_NativeTracker_nativeDestroy(JNIEnv*,jobject,jlong h){
 auto*s=reinterpret_cast<State*>(h);if(!s)return;std::lock_guard<std::mutex>g(s->lock);
 if(s->display!=EGL_NO_DISPLAY&&s->context!=EGL_NO_CONTEXT&&current(s)){if(s->program)glDeleteProgram(s->program);glDeleteTextures(3,s->tex);if(s->targetBuffer)glDeleteBuffers(1,&s->targetBuffer);if(s->resultBuffer)glDeleteBuffers(1,&s->resultBuffer);}
 if(s->display!=EGL_NO_DISPLAY){eglMakeCurrent(s->display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);if(s->surface!=EGL_NO_SURFACE)eglDestroySurface(s->display,s->surface);if(s->context!=EGL_NO_CONTEXT)eglDestroyContext(s->display,s->context);eglTerminate(s->display);}delete s;
}
extern "C" JNIEXPORT jstring JNICALL Java_com_efwiz_searsher_tracking_NativeTracker_nativeGpuInfo(JNIEnv*e,jobject,jlong h){auto*s=reinterpret_cast<State*>(h);return e->NewStringUTF(s?s->renderer.c_str():"CPU native");}
extern "C" JNIEXPORT jboolean JNICALL Java_com_efwiz_searsher_tracking_NativeTracker_nativeIsGpuAvailable(JNIEnv*,jobject,jlong h){auto*s=reinterpret_cast<State*>(h);return s&&s->gpu?JNI_TRUE:JNI_FALSE;}
extern "C" JNIEXPORT jboolean JNICALL Java_com_efwiz_searsher_tracking_NativeTracker_nativeIsGpuActive(JNIEnv*,jobject,jlong h){auto*s=reinterpret_cast<State*>(h);if(!s)return JNI_FALSE;std::lock_guard<std::mutex>g(s->lock);return s->gpuActive?JNI_TRUE:JNI_FALSE;}
extern "C" JNIEXPORT jfloatArray JNICALL Java_com_efwiz_searsher_tracking_NativeTracker_nativeSampleRegion(JNIEnv*e,jobject,jlong h,jfloat l,jfloat t,jfloat r,jfloat b){auto*s=reinterpret_cast<State*>(h);if(!s)return nullptr;std::lock_guard<std::mutex>g(s->lock);return sample(e,s,l,t,r,b);}
extern "C" JNIEXPORT jfloatArray JNICALL Java_com_efwiz_searsher_tracking_NativeTracker_nativeProcess(
 JNIEnv*e,jobject,jlong h,jobject yb,jint yo,jobject ub,jint uo,jobject vb,jint vo,jint sw,jint sh,
 jint yr,jint ys,jint ur,jint us,jint vr,jint vs,jint rot,jboolean mirror,jint scale,jfloatArray ta,jboolean preferGpu){
 auto*s=reinterpret_cast<State*>(h);if(!s)return nullptr;std::lock_guard<std::mutex>g(s->lock);
 auto*yp=static_cast<const uint8_t*>(e->GetDirectBufferAddress(yb));auto*up=static_cast<const uint8_t*>(e->GetDirectBufferAddress(ub));auto*vp=static_cast<const uint8_t*>(e->GetDirectBufferAddress(vb));
 jlong yc=e->GetDirectBufferCapacity(yb),uc=e->GetDirectBufferCapacity(ub),vc=e->GetDirectBufferCapacity(vb);
 if(!pack(s,yp,yc,yo,up,uc,uo,vp,vc,vo,sw,sh,yr,ys,ur,us,vr,vs,rot,mirror==JNI_TRUE,scale))return nullptr;
 jsize len=ta?e->GetArrayLength(ta):0;int count=len/kStride;if(count==0)return e->NewFloatArray(0);if(count>kMaxTargets||len!=count*kStride)return nullptr;
 jfloat*td=e->GetFloatArrayElements(ta,nullptr);if(!td)return nullptr;
 std::vector<uint32_t> found;bool gpu=preferGpu==JNI_TRUE&&gpuRun(s,td,count,found);if(!gpu){s->gpuActive=false;found.resize(count);for(int i=0;i<count;i++)found[i]=cpuRun(s,td+i*kStride);}
 std::vector<jfloat> out(size_t(count)*8,0.0f);
 for(int i=0;i<count;i++){uint32_t code=found[i];if(code==kNone)continue;int x=int((code&kIndexMask)%uint32_t(s->w)),y=int((code&kIndexMask)/uint32_t(s->w));
  const jfloat*tg=td+i*kStride;int pw=std::clamp(int(std::round(tg[2]*s->w)),2,s->w),ph=std::clamp(int(std::round(tg[3]*s->h)),2,s->h);int b=i*8;
  out[b]=1;out[b+1]=(x+pw*0.5f)/std::max(1,s->w-1);out[b+2]=(y+ph*0.5f)/std::max(1,s->h-1);
  out[b+3]=float(x)/s->w;out[b+4]=float(y)/s->h;out[b+5]=float(x+pw)/s->w;out[b+6]=float(y+ph)/s->h;
  out[b+7]=1.0f-float(code>>20u)/4095.0f;
 }
 e->ReleaseFloatArrayElements(ta,td,JNI_ABORT);jfloatArray result=e->NewFloatArray(out.size());e->SetFloatArrayRegion(result,0,out.size(),out.data());return result;
}
