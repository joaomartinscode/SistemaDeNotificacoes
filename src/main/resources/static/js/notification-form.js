document.addEventListener("DOMContentLoaded", function () {
    const channelSelect = document.getElementById("channelType");
    const emailFields = document.getElementById("emailFields");
    const webhookFields = document.getElementById("webhookFields");
    const toInput = document.getElementById("to");
    const webhookInput = document.getElementById("webhookUrl");

    function toggleChannelFields() {
        if (!channelSelect || !emailFields || !webhookFields) {
            return;
        }
        const isWebhook = channelSelect.value === "WEBHOOK";
        emailFields.classList.toggle("d-none", isWebhook);
        webhookFields.classList.toggle("d-none", !isWebhook);

        if (toInput) {
            toInput.required = !isWebhook;
        }
        if (webhookInput) {
            webhookInput.required = isWebhook;
        }
    }

    if (channelSelect) {
        channelSelect.addEventListener("change", toggleChannelFields);
        toggleChannelFields();
    }
});
