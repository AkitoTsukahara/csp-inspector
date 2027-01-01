for (const stages of document.querySelectorAll('.stages')) {
  const buttons = [...stages.querySelectorAll('button')];
  function select(selected) {
    for (const button of buttons) {
      const active = button === selected;
      button.setAttribute('aria-pressed', String(active));
      document.getElementById(button.getAttribute('aria-controls')).hidden = !active;
    }
  }
  select(buttons[0]);
  stages.hidden = false;
  for (const button of buttons) button.addEventListener('click', () => select(button));
}

const copyButton = document.querySelector('.copy');
const promptText = document.getElementById('agent-prompt');
const copyStatus = document.querySelector('.copy-status');

copyButton.hidden = false;
copyButton.addEventListener('click', async () => {
  try {
    await navigator.clipboard.writeText(promptText.textContent);
    copyStatus.textContent = copyButton.dataset.success;
  } catch {
    const range = document.createRange();
    range.selectNodeContents(promptText);
    const selection = window.getSelection();
    selection.removeAllRanges();
    selection.addRange(range);
    copyStatus.textContent = copyButton.dataset.failure;
  }
});
