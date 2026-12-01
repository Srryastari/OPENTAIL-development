#!/usr/bin/env python3
"""All 140 IDs: real Java/JNI frames vs independent exact CORE source build.

Host renderer timings are NOT Android display FPS or radio measurements.
Usage: JAVA_HOME=... python3 android/qa/test_full_offline_preview.py --core-dir pinned-effects50
"""
import argparse
import ctypes as C
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import sys

ROOT=Path(__file__).resolve().parents[2]
CPP=ROOT/'android/app/src/main/cpp'
JAVA=ROOT/'android/app/src/main/java/com/opentail/android'
PIN='601155a196a692792e60fd399505fdc676dc57d9'
IDENTITY_PIN='97f4e2fd29df5aa9249292cee2649404fc98ed48'
CONTINUITY_PIN=PIN
COLOR_PIN='4bfa66ce3a21336a49b0e290db327f1e2f30b30d'
COLOR_FILES={'wled_fx_compat.c','wled_fx_compat.h'}
CONTINUITY_FILES={'ot_auto_effects.c','ot_auto_effects.h'}
IDENTITY_FILES={'effects_1d.c','effects_1d.h'}
SOURCES=['wled_fx_compat.c','effects_1d.c','wled_1d.c','palette_1d.c','particle_system_1d.c','ot_auto_effects.c']

ORACLE=r'''
#include "effects_1d.h"
#include "palette_1d.h"
#include <stdlib.h>
typedef struct {ot_effects_1d_state_t s;ot_wled_palette_random_t pal;uint32_t seed;
 uint16_t id;ot_wled_rgb_t px[30];} oracle;
static uint8_t draw(void *ctx){uint32_t *s=ctx;*s^=*s<<13;*s^=*s>>17;*s^=*s<<5;return (uint8_t)*s;}
size_t ids(uint16_t *p){return ot_effects_1d_supported_ids(p,140);}
int flags(int id){ot_wled_fx_metadata_t m={0},w={0};if(!ot_effects_1d_metadata(id,&m))return -1;
 return m.supports_speed|m.supports_intensity<<1|m.supports_foreground<<2|
 m.supports_background<<3|m.supports_palette<<4|ot_wled_fx_metadata(id,&w)<<5;}
int palette_ok(int id,int pal){return ot_palette_1d_supported(id,pal);}
void *make(int id){oracle *p=calloc(1,sizeof(*p));p->id=id;p->seed=0x5eed1234;
 ot_effects_1d_reset(&p->s,0x5eed1234);ot_wled_palette_global_init(&p->pal,draw,&p->seed);return p;}
void drop(oracle *p){ot_wled_fx_reset(&p->s.wled);free(p);}
int frame_impl(oracle *p,uint32_t ms,int speed,int intensity,int bri,int palette,
 uint32_t fg,uint32_t bg,uint32_t third,int third_set,float hz,float magnitude,uint32_t *out){
 ot_wled_palette16_t custom;const ot_wled_palette16_t *resolved=NULL;
 const uint8_t stops[]={0,12,50,100,255,200,3,22};
 if(!ot_wled_palette_global_tick(&p->pal,ms,5,16,750,true,draw,&p->seed))return 0;
 if(palette==1)resolved=&p->pal.current;
 else if(palette>72){if(!ot_wled_palette_from_gradient_stops(stops,2,&custom))return 0;resolved=&custom;}
 ot_wled_audio_peak_t audio={hz,magnitude};
 ot_wled_fx_config_t cfg={.effect_id=p->id,.speed=speed,.intensity=intensity,
 .brightness=bri,.palette_id=palette,.frame_time_ms=16,
 .foreground={(uint8_t)(fg>>16),(uint8_t)(fg>>8),(uint8_t)fg},
 .background={(uint8_t)(bg>>16),(uint8_t)(bg>>8),(uint8_t)bg},
 .tertiary={(uint8_t)(third>>16),(uint8_t)(third>>8),(uint8_t)third},
 .tertiary_set=third_set!=0,
 .audio_peak=&audio,.resolved_palette=resolved};
 if(!ot_effects_1d_render(&cfg,&p->s,ms,p->px,30))return 0;
 for(int i=0;i<30;i++)out[i]=0xff000000u|(uint32_t)p->px[i].r<<16|(uint32_t)p->px[i].g<<8|p->px[i].b;
 return 1;
}
int frame(oracle *p,uint32_t ms,int speed,int intensity,int bri,int palette,
 uint32_t fg,uint32_t bg,float hz,float magnitude,uint32_t *out){
 return frame_impl(p,ms,speed,intensity,bri,palette,fg,bg,0,0,hz,magnitude,out);
}
int frame3(oracle *p,uint32_t ms,int speed,int intensity,int bri,int palette,
 uint32_t fg,uint32_t bg,uint32_t third,int present,float hz,float magnitude,uint32_t *out){
 return frame_impl(p,ms,speed,intensity,bri,palette,fg,bg,third,present,hz,magnitude,out);
}
'''

DRIVER=r'''package com.opentail.android;
import java.io.*;import java.util.*;
public class FullPreviewHarness {
 public static void main(String[] args)throws Exception{
  BufferedReader in=new BufferedReader(new InputStreamReader(System.in));
  DataOutputStream out=new DataOutputStream(new BufferedOutputStream(System.out));
  OfflineCoreRenderer r=null;int[] colors=new int[30];Map<Integer,List<Long>> durations=new TreeMap<>();
  byte[] custom={0,12,50,100,(byte)255,(byte)200,3,22};String line;
  try{while((line=in.readLine())!=null){
   String[] f=line.split(",");int reset=Integer.parseInt(f[0]),id=Integer.parseInt(f[1]);
   if(reset!=0){if(r!=null)r.close();r=new OfflineCoreRenderer(id,30);
    if(!r.available())throw new AssertionError("missing "+id);
    String[] roles=OfflineCoreRenderer.colorRoles(id);
    if(roles==null||roles.length!=3)throw new AssertionError("missing source roles "+id);
   }
   long ms=Long.parseLong(f[2]);int speed=Integer.parseInt(f[3]),intensity=Integer.parseInt(f[4]),bri=Integer.parseInt(f[5]),pal=Integer.parseInt(f[6]);
   int fg=(int)Long.parseLong(f[7]),bg=(int)Long.parseLong(f[8]);
   long start=System.nanoTime();
   boolean ok=f.length>9
    ?r.render(ms,16,speed,intensity,bri,pal,fg,bg,
        (int)Long.parseLong(f[9]),Integer.parseInt(f[10])==1,
        pal>72?custom:null,440,2048,true,colors)
    :r.render(ms,16,speed,intensity,bri,pal,fg,bg,pal>72?custom:null,440,2048,true,colors);
   long ns=System.nanoTime()-start;
   if(!ok)throw new AssertionError("rejected "+line);
   durations.computeIfAbsent(id,k->new ArrayList<>()).add(ns);
   for(int c:colors)out.writeInt(c);
  }}finally{if(r!=null){r.close();r.close();}out.flush();}
  System.err.print("{");boolean first=true;
  for(Map.Entry<Integer,List<Long>> e:durations.entrySet()){
   List<Long> v=e.getValue();Collections.sort(v);long sum=0;for(long n:v)sum+=n;
   if(!first)System.err.print(",");first=false;
   System.err.print("\""+e.getKey()+"\":{\"frames\":"+v.size()+",\"mean_ns\":"+(sum/v.size())+
    ",\"p50_ns\":"+v.get(v.size()/2)+",\"p95_ns\":"+v.get(v.size()*95/100)+",\"p99_ns\":"+v.get(v.size()*99/100)+"}");
  }System.err.println("}");
  for(int id:new int[]{54,55,56,84,103}) {
    String[] roles=OfflineCoreRenderer.colorRoles(id);
    if(roles==null || roles.length!=3 || roles[2]==null)
        throw new AssertionError("Missing source third color role: "+id);
    if(id==103 && roles[1]!=null)
        throw new AssertionError("Solid Glitter disabled middle slot compacted");
  }
  try(OfflineCoreRenderer invalid=new OfflineCoreRenderer(65535,30)){
   if(invalid.available())throw new AssertionError("unknown effect accepted");
  }
  try(OfflineCoreRenderer audio=new OfflineCoreRenderer(185,30)){
   if(audio.render(0,16,128,128,160,0,-1,0xff000000,null,0,0,false,colors))throw new AssertionError("fabricated audio");
   if(audio.render(0,16,128,128,160,0,-1,0xff000000,null,Float.NaN,2,true,colors))throw new AssertionError("NaN audio");
   if(audio.render(0,16,128,128,160,0,-1,0xff000000,null,440,2000,true,new int[29]))throw new AssertionError("bad buffer");
  }
  try(OfflineCoreRenderer palette=new OfflineCoreRenderer(65,30)){
   if(palette.render(0,16,128,128,160,200,-1,0xff000000,null,0,0,false,colors))throw new AssertionError("invented custom");
  }
  try(OfflineCoreRenderer speed=new OfflineCoreRenderer(9,30)){
   if(!speed.render(1000,16,0,128,160,0,-1,0xff000000,null,0,0,false,colors))throw new AssertionError("slow speed");
   int[] slow=colors.clone();
   if(!speed.render(1000,16,255,128,160,0,-1,0xff000000,null,0,0,false,colors))throw new AssertionError("fast speed");
   if(Arrays.equals(slow,colors))throw new AssertionError("Speed edit failed to update same-instance preview");
   if(!speed.render(1000,16,255,128,0,0,-1,0xff000000,null,0,0,false,colors))throw new AssertionError("brightness edit");
   for(int c:colors)if(c!=0xff000000)throw new AssertionError("absolute off");
  }
 }
}
'''

def run(args,**kw):
    return subprocess.check_output([str(x) for x in args],cwd=ROOT,**kw)

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--core-dir',type=Path,default=ROOT/'pinned-effects50')
    parser.add_argument('--continuity-dir',type=Path,default=ROOT/'pinned-effects80')
    parser.add_argument('--color-dir',type=Path,default=ROOT/'pinned-effects95')
    parser.add_argument('--identity-dir',type=Path,default=ROOT/'pinned-firmware127')
    args=parser.parse_args();core=args.core_dir.resolve()
    continuity=args.continuity_dir.resolve()
    colored=args.color_dir.resolve()
    identity=args.identity_dir.resolve()
    assert run(['git','-C',core,'rev-parse','HEAD'],text=True).strip()==PIN
    assert run(['git','-C',continuity,'rev-parse','HEAD'],text=True).strip()==CONTINUITY_PIN
    assert run(['git','-C',colored,'rev-parse','HEAD'],text=True).strip()==COLOR_PIN
    assert run(['git','-C',identity,'rev-parse','HEAD'],text=True).strip()==IDENTITY_PIN
    manifest=json.loads((CPP/'core/SOURCE.json').read_text())
    assert manifest['source_commit']==PIN
    assert manifest['seamless_loop_source_commit']==CONTINUITY_PIN
    assert set(manifest['seamless_loop_files'])==CONTINUITY_FILES
    assert manifest['color_slot_source_commit']==COLOR_PIN
    assert manifest['glitter_source_commit']==COLOR_PIN
    assert manifest['glitter_effect_ids']==[87,103]
    assert set(manifest['color_slot_files'])==COLOR_FILES
    assert manifest['core_identity_source_commit']==IDENTITY_PIN
    assert set(manifest['core_identity_files'])==IDENTITY_FILES
    for name,digest in manifest['files'].items():
        original_dir=(identity if name in IDENTITY_FILES else
                      colored if name in COLOR_FILES else
                      continuity if name in CONTINUITY_FILES else core)
        local=(CPP/'core'/name).read_bytes()
        original=(original_dir/'core-firmware/main'/name).read_bytes()
        assert local==original and hashlib.sha256(local).hexdigest()==digest,name
    catalog=[(int(i),n) for i,n in re.findall(r'new Effect\((\d+),\s*"([^"]+)"\)',(JAVA/'NativeEffectCatalog.java').read_text())]
    assert len(catalog)==140 and len(set(i for i,_ in catalog))==140
    jdk=Path(os.environ['JAVA_HOME'])
    with tempfile.TemporaryDirectory(prefix='all-effects-') as tmp:
        t=Path(tmp);(t/'oracle.c').write_text(ORACLE)
        original=core/'core-firmware/main'
        corrected=continuity/'core-firmware/main'
        color_source=colored/'core-firmware/main'
        identity_source=identity/'core-firmware/main'
        # CORE oracle and copied JNI compile independently from the same
        # immutable reconciled Effects #110 source, with no Android-only
        # colors or animations substituted.
        oracle_sources=[(identity_source if f in IDENTITY_FILES else
                         color_source if f in COLOR_FILES else
                         corrected if f in CONTINUITY_FILES else original)/f
                        for f in SOURCES]
        run(['cc','-std=c11','-O2','-shared','-fPIC',
             '-I',identity_source,'-I',color_source,'-I',corrected,'-I',original,t/'oracle.c',
             *oracle_sources,'-lm','-o',t/'oracle.so'])
        run(['cc','-std=c11','-O2','-shared','-fPIC','-I',CPP,'-I',CPP/'core',
             '-I',jdk/'include','-I',jdk/'include/linux',CPP/'preview.c',CPP/'preview_jni.c',
             *[CPP/'core'/f for f in SOURCES],'-lm','-o',t/'libopentail_preview.so'])
        (t/'FullPreviewHarness.java').write_text(DRIVER)
        run([jdk/'bin/javac','-d',t,JAVA/'OfflineCoreRenderer.java',t/'FullPreviewHarness.java'])
        lib=C.CDLL(str(t/'oracle.so'))
        lib.ids.argtypes=[C.POINTER(C.c_uint16)];lib.ids.restype=C.c_size_t
        native=(C.c_uint16*140)();assert lib.ids(native)==140
        assert set(native)==set(i for i,_ in catalog)
        lib.make.argtypes=[C.c_int];lib.make.restype=C.c_void_p
        lib.drop.argtypes=[C.c_void_p]
        lib.frame.argtypes=[C.c_void_p,C.c_uint32,*[C.c_int]*4,C.c_uint32,C.c_uint32,C.c_float,C.c_float,C.POINTER(C.c_uint32)]
        lib.frame.restype=C.c_int
        lib.frame3.argtypes=[C.c_void_p,C.c_uint32,*[C.c_int]*4,
            C.c_uint32,C.c_uint32,C.c_uint32,C.c_int,
            C.c_float,C.c_float,C.POINTER(C.c_uint32)]
        lib.frame3.restype=C.c_int
        # Dedicated Startup/Shutdown animations are true one-shots: they
        # advance through different frames and hold their final image.
        # A loop-seam assertion would be wrong for these intentional events.
        # Use the independent pinned CORE oracle, not a substituted UI demo.
        one_shots=(32769,32770,32771,32773,32787)
        event_duration=350+(255-128)*14
        assert len(one_shots)==5
        for fx in one_shots:
            h=lib.make(fx);samples=[]
            for ms in (0,event_duration//2,event_duration,
                       event_duration+300,event_duration+1200):
                rgb=(C.c_uint32*30)()
                assert lib.frame(h,ms,128,255,160,0,
                                 0xffd735f4,0xff174a03,440,2048,rgb),(fx,ms)
                samples.append(tuple(rgb))
            lib.drop(h)
            assert samples[0]!=samples[1] and samples[1]!=samples[2], \
                ('event did not animate through its one-shot',fx)
            assert samples[2]==samples[3]==samples[4], \
                ('one-shot terminal frame changed after completion',fx)
        # Every catalog ID receives a 16-second animation scan, including source
        # patterns with intentionally static frames. Report these rather than
        # declaring every byte-identical static pattern a regression.
        motion={}
        for fx,name in catalog:
            h=lib.make(fx);seen=set();energy=[]
            for step in range(1000):
                rgb=(C.c_uint32*30)()
                assert lib.frame(h,step*16,128,180,160,0,
                                 0xffd735f4,0xff174a03,440,2048,rgb),(fx,step)
                seen.add(tuple(rgb))
                energy.append(sum(((v>>16)&255)+((v>>8)&255)+(v&255) for v in rgb))
            lib.drop(h)
            motion[str(fx)]={'name':name,'distinct_frames':len(seen),
                             'mean_rgb_sum':sum(energy)/len(energy),
                             'max_rgb_sum':max(energy)}
            if fx in (1,26,38,91) or fx>=32768:
                assert len(seen)>1,('phone animation regression',fx,name)
        print("MOTION_SCAN: "+json.dumps({'effects':len(motion),
            'static_ids':[k for k,v in motion.items() if v['distinct_frames']==1],
            'phone_effects':{k:motion[k] for k in ('1','26','38','91','32777','32781')},
            'proprietary_moving':sum(motion[str(i)]['distinct_frames']>1 for i in range(32768,32788))}),file=sys.stderr)
        expected=bytearray();plan=[];rows=[];count=0
        frame=(C.c_uint32*30)()
        for effect,name in catalog:
            flags=lib.flags(effect)
            profiles=[(0,0,0,0,0xffd735f4,0xff174a03),
                      (0,128,160,0,0xffd735f4,0xff174a03),
                      (255,128,160,0,0xffd735f4,0xff174a03),
                      (128,255,255,0,0xff12bc56,0xffe540c9)]
            for pal in range(1,73):
                if lib.palette_ok(effect,pal):profiles.append((128,128,160,pal,0xffd735f4,0xff174a03))
            if flags&16:profiles.append((128,128,160,200,0xffd735f4,0xff174a03))
            hashes=[];start_count=count
            named_phone_dynamic=(1,26,38,91)
            for profile_index,profile in enumerate(profiles):
                speed,intensity,bri,pal,fg,bg=profile
                handle=lib.make(effect);h=hashlib.sha256()
                distinct_frames=set() if profile_index==1 and (
                    effect>=32768 or effect in named_phone_dynamic) else None
                frames=420 if pal==1 else 180 if profile_index<4 else 12
                for step in range(frames):
                    # Change all authoring parameters without resetting native state.
                    if step==80 and profile_index==3:
                        speed,intensity,bri,fg,bg=240,32,24,0xff336699,0xffcd2480
                    ms=step*16
                    assert lib.frame(handle,ms,speed,intensity,bri,pal,fg,bg,440,2048,frame),(effect,profile,step)
                    data=b''.join(int(x).to_bytes(4,'big') for x in frame)
                    if distinct_frames is not None:
                        distinct_frames.add(hashlib.sha256(data).digest())
                    if bri==0:assert all(x==0xff000000 for x in frame),(effect,'zero brightness')
                    expected.extend(data);h.update(data)
                    plan.append(','.join(map(str,[int(step==0),effect,ms,speed,intensity,bri,pal,fg,bg])))
                    count+=1
                if distinct_frames is not None:
                    assert len(distinct_frames)>1, (
                        effect,name,'does not animate across 180 offline frames')
                hashes.append(h.hexdigest());lib.drop(handle)
            rows.append({'id':effect,'name':name,'source_adapter':bool(flags&32),
                         'speed_supported':bool(flags&1),'intensity_supported':bool(flags&2),
                         'palette_supported':bool(flags&16),'profiles':len(profiles),
                         'frames':count-start_count,'speed_0_vs_255_trace_differs':hashes[1]!=hashes[2]})
        # Exercise all 13 source-proven third-slot consumers in JNI,
        # including explicit black and changing only third while preserving the
        # first two colors. No fabricated Android-only frame substitution.
        third_consumers=(28,29,34,38,50,52,54,55,56,84,87,95,103)
        for fx in third_consumers:
            for idx,third in enumerate((0x000000,0xff0000,0x0000ff)):
                h=lib.make(fx)
                for step in range(24):
                    ms=step*64
                    # Aurora's third RGB is source-authentic only when
                    # Color 1/2/3 palette 4 is selected; default is palette 50.
                    palette=4 if fx==38 else 0
                    assert lib.frame3(h,ms,128,200,255,palette,0x00ff00,0x220033,
                        third,1,440,2048,frame),(fx,ms,third)
                    pixels=b''.join(int(x).to_bytes(4,'big') for x in frame)
                    expected.extend(pixels)
                    plan.append(','.join(map(str,[int(step==0),fx,ms,128,200,255,
                        palette,0x00ff00,0x220033,third,1])))
                    count+=1
                lib.drop(h)
        result=subprocess.run([str(jdk/'bin/java'),'-Djava.library.path='+str(t),'-cp',str(t),
                               'com.opentail.android.FullPreviewHarness'],
                              input=('\n'.join(plan)+'\n').encode(),capture_output=True,check=True)
        assert result.stdout==expected,'JNI frames differ from authoritative CORE'
        timings=json.loads(result.stderr)
        for row in rows:
            row['jni_timing']=timings[str(row['id'])]
            row['host_renderer_only_fps']=round(1e9/row['jni_timing']['mean_ns'],1)
        report={'core_commit':PIN,'seamless_loop_commit':CONTINUITY_PIN,'color_slot_commit':COLOR_PIN,'candidate_commit':run(['git','rev-parse','HEAD'],text=True).strip(),
                'tracked_android_dirty':bool(run(['git','diff','--name-only','HEAD','--','android'],text=True).strip()),
                'effects':len(rows),'source_adapters':sum(r['source_adapter'] for r in rows),
                'frames':count,'argb_bytes':len(expected),'parity':'byte-exact JNI vs independent pinned CORE build',
                'timing_scope':'Linux host JNI renderer only; excludes Android display/composition/microphone acquisition/BLE. Not measured phone FPS.',
                'audio_fixture':'test input 440 Hz, PCM magnitude 2048; app uses live Android microphone, never this fixture',
                'motion_scan':motion,'tertiary_effects_tested':list(third_consumers),
                'per_effect':rows}
        print(json.dumps(report,indent=2))

if __name__=='__main__':main()
