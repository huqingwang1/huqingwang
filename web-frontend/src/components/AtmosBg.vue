<template>
  <!-- B 沉浸氛围版动态背景：夜间路网 + 长曝光光轨（canvas 实时绘制） -->
  <canvas ref="cv" class="atmos-bg" aria-hidden="true" />
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue'

const props = defineProps({
  // full = 登录页（全强度）；low = AI 客服页（仅渐变呼吸 + 微弱光轨，不干扰阅读）
  intensity: { type: String, default: 'full' }
})

const FULL = props.intensity === 'full'
const cv = ref(null)
let ctx = null
let raf = 0
let ro = null
let W = 0, H = 0
let samples = []
let vehicles = []
let running = false

const reduce = typeof window !== 'undefined' &&
  window.matchMedia('(prefers-reduced-motion: reduce)').matches

// 9 条贝塞尔高速路（相对坐标 0~1）
const ROADS = [
  [[-.1,.12],[.26,.02],[.52,.26],[1.1,.10]],
  [[-.1,.30],[.24,.52],[.58,.22],[1.1,.34]],
  [[-.1,.52],[.30,.66],[.56,.44],[1.1,.56]],
  [[-.1,.74],[.32,.94],[.64,.62],[1.1,.82]],
  [[-.1,.88],[.36,.78],[.70,.92],[1.1,.96]],
  [[.08,-.1],[.16,.36],[.42,.58],[.26,1.1]],
  [[.48,-.1],[.58,.38],[.36,.60],[.58,1.1]],
  [[.80,-.1],[.88,.42],[.82,.72],[.98,1.1]],
  [[.34,-.1],[.40,.50],[.70,.70],[.44,1.1]]
]
const TYPES = ['amber','cyan','amber','amber','cyan','amber','cyan','amber','cyan']

function bez(p0,p1,p2,p3,t){
  const u=1-t,a=u*u*u,b=3*u*u*t,c=3*u*t*t,d=t*t*t
  return {x:a*p0.x+b*p1.x+c*p2.x+d*p3.x, y:a*p0.y+b*p1.y+c*p2.y+d*p3.y}
}
function build(){
  samples = ROADS.map(r=>{
    const p={x:r[0][0]*W,y:r[0][1]*H},q={x:r[1][0]*W,y:r[1][1]*H},
          s={x:r[2][0]*W,y:r[2][1]*H},e={x:r[3][0]*W,y:r[3][1]*H}
    const pts=[]; for(let i=0;i<=280;i++) pts.push(bez(p,q,s,e,i/280)); return pts
  })
  vehicles=[]
  if(FULL){
    samples.forEach((pts,i)=>{ const n=(i%2===0)?4:3
      for(let k=0;k<n;k++) vehicles.push({road:i,t:Math.random(),spd:0.040+Math.random()*0.035}) })
  }
}
function resize(){
  if(!ctx) return
  const dpr=Math.min(window.devicePixelRatio||1,2)
  const host=cv.value && cv.value.parentElement
  if(!host) return
  W=host.clientWidth; H=host.clientHeight
  if(W===0||H===0) return
  cv.value.width=W*dpr; cv.value.height=H*dpr
  ctx.setTransform(dpr,0,0,dpr,0,0)
  build()
}
function draw(time){
  if(!ctx||W===0||H===0) return
  ctx.clearRect(0,0,W,H)
  const p=(Math.sin(time/24000)+1)/2
  const g=ctx.createLinearGradient(0,0,W,H)
  g.addColorStop(0,'#0A0F1A'); g.addColorStop(.55,p>.5?'#0E1626':'#0B1320'); g.addColorStop(1,'#101B2E')
  ctx.fillStyle=g; ctx.fillRect(0,0,W,H)

  // 角部氛围光：给背景一个光的来向与层次（电影感核心）
  // 用 lighter 叠加：青(左上) / 琥珀(右下，呼应光轨暖色) / 靛(右上) 三处柔和光晕，
  // 强度随 intensity 缩放；内页(low)更克制，避免干扰阅读。
  const cx = Math.max(W, H)
  const glowA = FULL ? 0.20 : 0.09
  const glowB = FULL ? 0.16 : 0.07
  const glowC = FULL ? 0.13 : 0.05
  ctx.save()
  ctx.globalCompositeOperation = 'lighter'
  let cg1 = ctx.createRadialGradient(0, 0, 0, 0, 0, cx * 0.78)
  cg1.addColorStop(0, 'rgba(56,189,248,' + glowA + ')')
  cg1.addColorStop(1, 'rgba(56,189,248,0)')
  ctx.fillStyle = cg1; ctx.fillRect(0, 0, W, H)
  let cg2 = ctx.createRadialGradient(W, H, 0, W, H, cx * 0.78)
  cg2.addColorStop(0, 'rgba(245,158,11,' + glowB + ')')
  cg2.addColorStop(1, 'rgba(245,158,11,0)')
  ctx.fillStyle = cg2; ctx.fillRect(0, 0, W, H)
  let cg3 = ctx.createRadialGradient(W, 0, 0, W, 0, cx * 0.6)
  cg3.addColorStop(0, 'rgba(99,102,241,' + glowC + ')')
  cg3.addColorStop(1, 'rgba(99,102,241,0)')
  ctx.fillStyle = cg3; ctx.fillRect(0, 0, W, H)
  ctx.restore()

  // 极淡城市网格（仅 full）
  if(FULL){
    ctx.strokeStyle='rgba(148,163,184,0.04)'; ctx.lineWidth=1
    for(let x=0;x<W;x+=96){ctx.beginPath();ctx.moveTo(x,0);ctx.lineTo(x,H);ctx.stroke()}
    for(let y=0;y<H;y+=96){ctx.beginPath();ctx.moveTo(0,y);ctx.lineTo(W,y);ctx.stroke()}
  }

  // 路面（深灰底 + 细描边）
  samples.forEach(pts=>{
    ctx.beginPath(); ctx.moveTo(pts[0].x,pts[0].y)
    for(let i=1;i<pts.length;i++) ctx.lineTo(pts[i].x,pts[i].y)
    ctx.strokeStyle='rgba(30,41,59,0.9)'; ctx.lineWidth=10; ctx.lineCap='round'; ctx.stroke()
    ctx.strokeStyle='rgba(51,65,85,0.45)'; ctx.lineWidth=1.2; ctx.stroke()
  })

  // 长曝光光轨
  const trailA = FULL ? 1 : 0.5
  const trailW = amber => FULL ? (amber?3.4:2.4) : (amber?2:1.6)
  const trailBlur = amber => FULL ? (amber?26:20) : (amber?12:9)
  samples.forEach((pts,i)=>{
    const type=TYPES[i], len=pts.length, amber=type==='amber'
    const head=((time/1000)*(amber?0.045:0.032)+i*0.13)%1
    const start=Math.floor(head*len), tail=Math.floor(len*(FULL?0.20:0.14))
    const grad=ctx.createLinearGradient(pts[0].x,pts[0].y,pts[len-1].x,pts[len-1].y)
    if(amber){grad.addColorStop(0,'rgba(245,158,11,0)');grad.addColorStop(.55,'rgba(245,158,11,'+(0.9*trailA)+')');grad.addColorStop(1,'rgba(248,113,113,'+(0.95*trailA)+')')}
    else{grad.addColorStop(0,'rgba(34,211,238,0)');grad.addColorStop(.55,'rgba(34,211,238,'+(0.75*trailA)+')');grad.addColorStop(1,'rgba(56,189,248,'+(0.9*trailA)+')')}
    ctx.save()
    ctx.shadowBlur=trailBlur(amber); ctx.shadowColor=amber?'rgba(245,158,11,.7)':'rgba(34,211,238,.6)'
    ctx.strokeStyle=grad; ctx.lineWidth=trailW(amber); ctx.lineCap='round'
    ctx.beginPath()
    for(let k=0;k<tail;k++){ const pt=pts[(start+k)%len]; k===0?ctx.moveTo(pt.x,pt.y):ctx.lineTo(pt.x,pt.y) }
    ctx.stroke(); ctx.restore()
  })

  // 车辆光点（仅 full）
  if(FULL){
    vehicles.forEach(v=>{
      const pts=samples[v.road], idx=Math.floor(((v.t+time/1000*v.spd)%1)*pts.length), pt=pts[idx]
      const amber=TYPES[v.road]==='amber'
      ctx.save()
      ctx.shadowBlur=18; ctx.shadowColor=amber?'rgba(245,158,11,.9)':'rgba(34,211,238,.85)'
      ctx.fillStyle=amber?'#FCD34D':'#A5F3FC'
      ctx.beginPath(); ctx.arc(pt.x,pt.y,2.8,0,Math.PI*2); ctx.fill()
      ctx.restore()
    })
  }

  // 电影感暗角：四角压暗、中心通透，把视觉聚焦到中部内容（全强度更明显）
  const vig = FULL ? 0.6 : 0.45
  let vg = ctx.createRadialGradient(W/2, H/2, Math.min(W,H)*0.32, W/2, H/2, Math.max(W,H)*0.75)
  vg.addColorStop(0, 'rgba(0,0,0,0)')
  vg.addColorStop(1, 'rgba(0,0,0,' + vig + ')')
  ctx.fillStyle = vg; ctx.fillRect(0, 0, W, H)
}
function loop(t){ if(running && !document.hidden) draw(t); if(running) raf=requestAnimationFrame(loop) }

onMounted(()=>{
  ctx = cv.value.getContext('2d')
  resize()
  window.addEventListener('resize', resize)
  if(cv.value.parentElement && 'ResizeObserver' in window){
    ro = new ResizeObserver(()=>resize())
    ro.observe(cv.value.parentElement)
  }
  if(reduce){ draw(0); return }
  running = true
  raf = requestAnimationFrame(loop)
})
onBeforeUnmount(()=>{
  running = false
  if(raf) cancelAnimationFrame(raf)
  if(ro) ro.disconnect()
  window.removeEventListener('resize', resize)
})
</script>

<style scoped>
.atmos-bg{
  position:absolute; inset:0; width:100%; height:100%;
  z-index:0; pointer-events:none; display:block;
}
</style>
