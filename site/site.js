const stages = document.querySelector('.stages');
const stageButtons = [...stages.querySelectorAll('button')];

function showStage(selected) {
  for (const button of stageButtons) {
    const active = button === selected;
    button.setAttribute('aria-pressed', String(active));
    document.getElementById(button.getAttribute('aria-controls')).hidden = !active;
  }
}

stages.hidden = false;
showStage(stageButtons[0]);
for (const button of stageButtons) button.addEventListener('click', () => showStage(button));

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
