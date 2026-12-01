module AgdaAutoFillIntegrationTest where
data Nat : Set where
  zero : Nat
  suc : Nat → Nat
_+_ : Nat → Nat → Nat
zero + n = n
suc n + m = {! !}
