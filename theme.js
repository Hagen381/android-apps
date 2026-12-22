const fs=require('fs');const path=require('path');
const dir=process.argv[2];
const KEEP=new Set(['FFFF5A4A','FFE24B4A']); // Fehlermeldungen bleiben rot
function reddish(hex){const r=parseInt(hex.slice(2,4),16),g=parseInt(hex.slice(4,6),16),b=parseInt(hex.slice(6,8),16);
 const mx=Math.max(r,g,b),mn=Math.min(r,g,b);if(mx===0)return false;const s=(mx-mn)/mx;if(s<0.12)return false;
 let h;const d=mx-mn;if(mx===r)h=((g-b)/d)%6;else if(mx===g)h=(b-r)/d+2;else h=(r-g)/d+4;h*=60;if(h<0)h+=360;
 return h<=35||h>=330;}
let total=0;
for(const f of fs.readdirSync(dir).filter(f=>f.endsWith('.kt'))){
 const p=path.join(dir,f);let s=fs.readFileSync(p,'utf8');const orig=s;
 // Konstanten in Sport und Col zu Getter machen
 s=s.replace(/const val (\w+) = (0x[0-9A-Fa-f]{8})\.toInt\(\)/g,(m,n,h)=>reddish(h.slice(2).toUpperCase())&&!KEEP.has(h.slice(2).toUpperCase())?`val ${n} get() = tc(${h}.toInt())`:m);
 // übrige Literale umhüllen (nicht die schon umhüllten)
 s=s.replace(/(?<!tc\()\b(0x[0-9A-Fa-f]{8})(\.toInt\(\))?/g,(m,h,ti)=>{const H=h.slice(2).toUpperCase();if(!reddish(H)||KEEP.has(H))return m;total++;return `tc(${h}${ti||''})`;});
 if(s!==orig){fs.writeFileSync(p,s);console.log('geändert',f);}
}
console.log('Literale',total);
