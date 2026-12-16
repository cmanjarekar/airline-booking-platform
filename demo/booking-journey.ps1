# Books a flight, changes it, cancels it, then books another while the GDS is down.
# Start the stack first: docker compose up -d --build

$ErrorActionPreference = 'Stop'
$shopping = 'http://localhost:8081/v1'
$orders = 'http://localhost:8082/v1'
$gds = 'http://localhost:8090/gds'
$date = (Get-Date).AddDays(45).ToString('yyyy-MM-dd')

function Find-Offer($fareBrand, $index = 0) {
    $result = Invoke-RestMethod "$shopping/offers?origin=LHR&destination=JFK&date=$date"
    Write-Host "  search answered from: $($result.source)"
    @($result.offers | Where-Object fareBrand -eq $fareBrand)[$index]
}

function Send-Json($url, $body, $headers = @{}) {
    Invoke-RestMethod $url -Method Post -ContentType 'application/json' -Headers $headers -Body ($body | ConvertTo-Json -Depth 5)
}

function New-Order($offer) {
    Send-Json "$orders/orders" @{
        offerId      = $offer.offerId
        passengers   = @(@{ givenName = 'Ada'; surname = 'Example' })
        paymentToken = 'tok_visa'
    } @{ 'Idempotency-Key' = [guid]::NewGuid().ToString() }
}

function Wait-Order($reference, $states, $seconds = 60) {
    for ($i = 0; $i -lt $seconds * 4; $i++) {
        $order = Invoke-RestMethod "$orders/orders/$reference"
        if ($order.state -in $states) { return $order }
        Start-Sleep -Milliseconds 250
    }
    throw "Order $reference is still $($order.state)"
}

function Show-Order($order) {
    Write-Host ("  {0} is {1}: {2} {3}, paid GBP {4:N2}, PNR {5}" -f $order.reference, $order.state,
        $order.flight.flightNumber, $order.flight.fareBrand, ($order.paidMinor / 100), $order.pnr)
}

Write-Host "`n1. Book an ECONOMY_LIGHT fare"
$order = New-Order (Find-Offer 'ECONOMY_LIGHT')
$order = Wait-Order $order.reference @('CONFIRMED', 'FAILED')
Show-Order $order

Write-Host "`n2. Change to a later ECONOMY_FLEX flight (fare difference plus the change fee)"
$null = Send-Json "$orders/orders/$($order.reference)/changes" @{ offerId = (Find-Offer 'ECONOMY_FLEX' 1).offerId }
$order = Wait-Order $order.reference @('CONFIRMED')
Show-Order $order

Write-Host "`n3. Cancel it. Flex fares are refundable; the change fee is not"
$quote = Invoke-RestMethod "$orders/orders/$($order.reference)/cancellation-quote"
Write-Host ("  refund offered: GBP {0:N2}" -f ($quote.refundMinor / 100))
$null = Invoke-RestMethod "$orders/orders/$($order.reference)/cancellation" -Method Post
$order = Wait-Order $order.reference @('CANCELLED')
Show-Order $order
$order.history | ForEach-Object { Write-Host "    $($_.state): $($_.detail)" }

Write-Host "`n4. Book while the GDS is down"
$offer = Find-Offer 'BUSINESS_FLEX'
$healthy = Invoke-RestMethod "$gds/admin/faults"
$null = Invoke-RestMethod "$gds/admin/faults" -Method Put -ContentType 'application/json' -Body '{"errorPercent":100,"latencyMs":80}'
try {
    $order = New-Order $offer
    Start-Sleep -Seconds 5
    Show-Order (Invoke-RestMethod "$orders/orders/$($order.reference)")
} finally {
    $null = Invoke-RestMethod "$gds/admin/faults" -Method Put -ContentType 'application/json' -Body ($healthy | ConvertTo-Json)
}
Write-Host "  the GDS is back"
Show-Order (Wait-Order $order.reference @('CONFIRMED', 'FAILED'))
