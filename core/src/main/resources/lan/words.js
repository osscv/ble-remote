'use strict';
/*
 * The page in the visitor's language: English as written in it, or Simplified Chinese from the table
 * below. Names of modes and scenes come from the phone, in the phone's language. "?lang=en" or
 * "?lang=zh" in the address decides instead of the browser.
 */
const CHINESE = /^zh\b/i.test(new URLSearchParams(location.search).get('lang') || navigator.language || '');
const WORDS = {
  'Remote': '遥控',
  'Same Wi-Fi': '同一 Wi-Fi',
  'From anywhere, locked end to end': '随处可用，端到端加密',
  'Join the remote': '加入遥控',
  'Enter the 6-digit PIN shown on the other phone.': '请输入另一台手机上显示的 6 位配对码。',
  'Your name': '你的名字',
  'PIN': '配对码',
  'Join': '加入',
  'Connected': '已连接',
  'What shall we play?': '今天玩点什么？',
  'Chat': '聊天',
  'Call': '通话',
  'mode': '模式',
  'pause': '暂停',
  'one step': '一级',
  'STOP': '停止',
  'Stop': '停止',
  'Stopping…': '正在停止…',
  'Control is on hold. The other phone pressed STOP; you can control again once they allow it.': '操作已暂停。对方按下了停止，等对方允许后你才能继续控制。',
  'You can watch and chat. The other phone does not let others change anything right now.': '你可以观看和聊天。对方目前不允许其他人改变任何东西。',
  'Taking turns': '轮流控制',
  'Get in line': '排队',
  'Take control': '开始控制',
  'Feel it here too': '在这里也能感受到',
  'This phone vibrates along with what plays.': '这台手机会跟着播放内容一起振动。',
  'Modes': '模式',
  'Level': '强度',
  'Less': '轻一点',
  'Pause': '暂停',
  'More': '强一点',
  'Scenes and programs': '场景和方案',
  'Kinds': '种类',
  'Close': '关闭',
  'Messages': '消息',
  'Your message': '你的消息',
  'Message': '消息',
  'Send': '发送',
  'End the call and close': '结束通话并关闭',
  'The server does not answer': '服务器没有响应',
  'Enter the PIN again.': '请重新输入配对码。',
  'That did not work': '没有成功',
  'All': '全部',
  'Play {0}, {1}': '播放 {0}，{1}',
  'Not connected. Trying again…': '未连接，正在重试…',
  'Running': '运行中',
  'Paused': '已暂停',
  'Stopping': '正在停止',
  'Pick a mode or a scene.': '选择一个模式或场景。',
  '{0} (you)': '{0}（你）',
  'End': '结束',
  'Now: {0}': '现在：{0}',
  'Next: {0}': '接下来：{0}',
  'in {0}': '{0} 后',
  'off': '关闭',
  'paused': '已暂停',
  'Chat, {0} new': '聊天，{0} 条新消息',
  'Join the call': '加入通话',
  'Nobody is in the call yet. The other phone starts it.': '通话里还没有人，由另一台手机发起。',
  'The other side': '对方',
  'Not connected to the other phone.': '没有连接到另一台手机。',
  'This page needs https. Whoever runs this server has to switch it on.': '这个页面需要 https，请服务器的管理者开启。',
  'Open the whole link you were sent. The part after the # is missing.': '请打开收到的完整链接，# 后面的部分不见了。',
  'This link is damaged. Ask for it again.': '这个链接已损坏，请对方重新发送。',
  'You': '你',
  'Microphone': '麦克风',
  'Camera': '摄像头',
  'Other camera': '切换摄像头',
  'End the call': '结束通话',
  'Waiting for the others to join the call…': '等待其他人加入通话…',
  'The other camera does not work.': '另一个摄像头无法使用。',
  'Tap the picture to hear the sound.': '点一下画面即可听到声音。',
  'The connection is weak…': '连接不稳定…',
  'The direct connection did not work. Some networks need a TURN server.': '无法直接连接。有些网络需要 TURN 服务器。',
  'Calling…': '正在呼叫…',
  'The call has ended.': '通话已结束。',
};

/** `text` in the visitor's language; {0}, {1}… are filled in. */
function tr(text, ...args) {
  const out = CHINESE && Object.hasOwn(WORDS, text) ? WORDS[text] : text;
  return out.replace(/\{(\d)\}/g, (all, i) => i in args ? args[i] : all);
}

/** Everything that stands in the page itself. */
function translatePage() {
  if (!CHINESE) return;
  document.documentElement.lang = 'zh-CN';
  document.title = tr(document.title);
  const walk = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, n => n.parentElement.closest('script, style') ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT);
  while (walk.nextNode()) {
    const n = walk.currentNode, text = n.data.trim();
    if (Object.hasOwn(WORDS, text)) n.data = n.data.replace(text, WORDS[text]);
  }
  for (const name of ['aria-label', 'placeholder', 'title']) {
    for (const e of document.querySelectorAll('[' + name + ']')) e.setAttribute(name, tr(e.getAttribute(name)));
  }
}
translatePage();
