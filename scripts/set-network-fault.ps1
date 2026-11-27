param([ValidateSet('NORMAL','LATENCY','DISCONNECT')][string]$Mode='NORMAL',[int]$LatencyMs=800,[int]$JitterMs=100,[string]$ProxyApi='http://localhost:8474')
$ErrorActionPreference='Stop'
$uri="$ProxyApi/proxies/recommendation"
$proxy=Invoke-RestMethod $uri -UserAgent 'tamagotchi-pr8'
if($proxy.upstream -ne 'host.docker.internal:8083'){throw 'Неожиданный upstream; изменение отменено.'}
$name='tamagotchi-pr8-latency'
if(@($proxy.toxics|Where-Object name -eq $name).Count){$null=Invoke-RestMethod -Method Delete "$uri/toxics/$name" -UserAgent 'tamagotchi-pr8'}
$body=@{name='recommendation';listen=$proxy.listen;upstream=$proxy.upstream;enabled=($Mode -ne 'DISCONNECT')}|ConvertTo-Json
$null=Invoke-RestMethod -Method Post -Uri $uri -ContentType 'application/json' -Body $body -UserAgent 'tamagotchi-pr8'
if($Mode -eq 'LATENCY'){
 $body=@{name=$name;type='latency';stream='downstream';toxicity=1.0;attributes=@{latency=$LatencyMs;jitter=$JitterMs}}|ConvertTo-Json -Depth 4
 $null=Invoke-RestMethod -Method Post -Uri "$uri/toxics" -ContentType 'application/json' -Body $body -UserAgent 'tamagotchi-pr8'
}
Invoke-RestMethod $uri -UserAgent 'tamagotchi-pr8'|Select-Object name,enabled,toxics
