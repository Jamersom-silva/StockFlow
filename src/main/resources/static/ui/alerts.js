// Um aviso por novo episódio ou aumento de gravidade; ACK e RESOLVED não disparam.
const severity={PREVENTIVE:0,ATTENTION:1,URGENT:2,CRITICAL:3,EXPIRED:4};
export class AlertTracker {
  constructor(){this.seen=new Map();}
  update(alerts) {
    const created=[];
    for(const a of alerts) {
      if(a.state!=='OPEN')continue;
      const key=a.id+':'+a.episode,rank=severity[a.severity]??0;
      const previous=this.seen.get(key);
      if(previous===undefined||rank>previous)created.push(a);
      this.seen.delete(key);this.seen.set(key,Math.max(previous??rank,rank));
    }
    while(this.seen.size>10000)this.seen.delete(this.seen.keys().next().value);
    return created;
  }
}
// Som funcional local, sem arquivo externo. A ativação depende de interação do usuário.
export class AlertSound {
  constructor(){this.context=null;this.enabled=false;}
  async enable(){
    const Context=globalThis.AudioContext||globalThis.webkitAudioContext;
    if(!Context)throw new Error('Este navegador não oferece áudio Web.');
    this.context??=new Context();await this.context.resume();
    if(this.context.state!=='running')throw new Error('O navegador bloqueou o áudio.');
    this.enabled=true;this.play();
  }
  disable(){this.enabled=false;}
  play(){
    if(!this.enabled||this.context?.state!=='running')return false;
    const t=this.context.currentTime;
    for(const offset of [0,0.24]){
      const osc=this.context.createOscillator(),gain=this.context.createGain();
      osc.frequency.value=780;osc.type='sine';gain.gain.setValueAtTime(0,t+offset);
      gain.gain.linearRampToValueAtTime(.1,t+offset+.025);
      gain.gain.exponentialRampToValueAtTime(.001,t+offset+.16);
      osc.connect(gain);gain.connect(this.context.destination);
      osc.start(t+offset);osc.stop(t+offset+.18);
    }
    return true;
  }
}
