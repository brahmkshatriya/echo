<#macro display>
    <title><#if pageName == "lib">Echo Library Docs<#else>${pageName} — Echo Library Docs</#if></title>
    <@template_cmd name="pathToRoot">
    <link href="${pathToRoot}images/logo-icon.svg" rel="icon" type="image/svg">
    </@template_cmd>
</#macro>
