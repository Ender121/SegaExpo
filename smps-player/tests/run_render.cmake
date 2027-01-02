string(REPLACE "|" ";" EXTRA "${EXTRA}")
execute_process(COMMAND ${EXE} ${SRC} ${EXTRA} --wav ${OUT} --seconds 4 --assert-sound
                RESULT_VARIABLE rc OUTPUT_VARIABLE out ERROR_VARIABLE err)
message(STATUS "${out}${err}")
if(NOT rc EQUAL 0)
  message(FATAL_ERROR "fallo el render de prueba (codigo ${rc})")
endif()
