<script>window.app = @json($config);</script>
<style>button { color: {{ $color }}; }</style>
<script> {!! $wholeBody !!}</script>
<style>@if($condition) button { color: red; } @endif</style>
