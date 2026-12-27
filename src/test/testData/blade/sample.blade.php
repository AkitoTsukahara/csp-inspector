<script>start("fixture-code-sentinel")</script>
<button onclick="start()" style="color: red">Start</button>
<style>button { color: red }</style>
<script src="https://allowed.example/fixed.js"></script>
<script src="https://blocked.example/private.js?key=fixture-url-sentinel"></script>
<script src="{{ asset('fixture-dynamic-sentinel.js') }}"></script>
<button onclick="{!! $handler !!}">Dynamic</button>
<div style="@if($active)color:red@endif">Dynamic style</div>
<script nonce="{{ $nonce }}">start()</script>
<script type="{{ $type }}">start()</script>
<link rel="{{ $rel }}" href="https://blocked.example/theme.css">
<a href="{{ $href }}">Dynamic target</a>
{{-- <button onclick="comment()">Ignored</button> --}}
<?php $text = '<button onclick="phpOnly()">Ignored</button>'; ?>
<x-button onclick="componentOnly()" />
@if ($shown)
    <script src="https://blocked.example/conditional.js"></script>
@endif
<script @if($enabled) nonce="{{ $nonce }}" @endif>start()</script>
<script>{!! $script !!}</script>
<script type="application/json">{"enabled": true}</script>
<script nonce="fixture-nonce">start()</script>
