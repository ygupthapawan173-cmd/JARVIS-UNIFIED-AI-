"""CPU-only live model check. Constrain output to an arithmetic operator before Kotlin compilation."""
from pathlib import Path
import re
import subprocess
import torch
from transformers import AutoModelForCausalLM, AutoTokenizer

model_id = "Qwen/Qwen2.5-Coder-0.5B-Instruct"
torch.set_num_threads(2)
revision = "ea3f2471cf1b1f0db85067f1ef93848e38e88c25"
tok = AutoTokenizer.from_pretrained(model_id,revision=revision)
model = AutoModelForCausalLM.from_pretrained(model_id, revision=revision, use_safetensors=True).eval()
print("Model revision",model.config._commit_hash,flush=True)
root = Path("app/src/main/java/com/jarvis/assistant/pro/CodingProbe.kt").read_text()
template = root.split('fun source(op: String) = """')[1].split('"""')[0]
# Extract only the one Kotlin expression. No model-supplied source is executed.
line = next(x.strip() for x in template.splitlines() if "private fun add" in x)
def infer(phase, feedback=""):
    prompt = re.search('const val '+phase+' = "([^"]+)"',root)[1]
    if feedback:
        prompt = feedback
    messages = [{"role":"user","content":prompt+" Choose one of +, - or *."}]
    seed = tok.apply_chat_template(messages, tokenize=False, add_generation_prompt=True)
    context = seed + "fun add(a: Int, b: Int) = a"
    ids = tok(context, return_tensors="pt").input_ids
    with torch.inference_mode():
        logits = model(ids).logits[0,-1]
    choices = {op:float(logits[tok.encode(" "+op,add_special_tokens=False)[0]]) for op in "+-*"}
    op = max(choices, key=choices.get)
    print(phase, "selected", op,flush=True)
    return op

def check(op,phase,should_pass):
    assert op in ("+","-","*")
    function = line[:line.index("= a ")] + "= a " + op + " b"
    program = function + "\nfun main() { check(add(7,2)==9); check(add(-3,9)==6); check(add(0,-5)==-5) }\n"
    Path("Probe.kt").write_text(program)
    subprocess.run(["kotlinc","Probe.kt","-include-runtime","-d","Probe.jar"],check=True)
    r = subprocess.run(["java","-jar","Probe.jar"],capture_output=True,text=True)
    if should_pass and r.returncode:
        assert "Check failed" in r.stderr, r.stderr
        print(phase,"rejected by Kotlin regression tests",flush=True)
        return False
    if should_pass:
        assert r.returncode == 0,r.stderr
    else:
        assert r.returncode != 0 and "Check failed" in r.stderr
    print(phase,"verified",flush=True)
    return True

original = infer("CREATE")
assert check(original,"Generation",True)
check("-","Injected failure",False)
trial = infer("FIX")
if not check(trial,"Repair",True):
    observed = {"+":9,"-":5,"*":14}[trial]
    feedback = (f"Last implementation returned {observed} for 7 and 2. Expected 9. "
                "The failing function must compute the sum of two integers, including negative inputs. "
                "Complete Kotlin fun add(a: Int, b: Int) = a ? b. Return just the operator that implements addition.")
    trial = infer("FIX",feedback)
    assert check(trial,"Repair retry",True)
# The following Gradle step tests exactly the generated and repaired expressions.
assert original == trial
target = Path("app/src/test/java/com/jarvis/assistant/pro/FeatureArithmeticProbeTest.kt")
assert not target.exists()
target.write_text(template.replace("$"+"{operator(op)}",trial))
print("Kotlin fixture prepared for the Android test suite",flush=True)
