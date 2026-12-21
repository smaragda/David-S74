document.getElementById('load-map').addEventListener('click', function () {
    const frame = document.querySelector('.contact-map-wrapper iframe');
    frame.src = frame.dataset.src;
    frame.hidden = false;
    this.parentElement.hidden = true;
    frame.focus();
});
